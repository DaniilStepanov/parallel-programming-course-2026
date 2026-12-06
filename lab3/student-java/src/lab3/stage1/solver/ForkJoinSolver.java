package lab3.stage1.solver;

import lab3.Schedule;
import lab3.stage1.Index;
import lab3.stage1.Query;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

/**
 * Parallel solver built on a dedicated {@link ForkJoinPool} and {@link RecursiveTask}. Requests are still solved
 * one at a time; within a single request the first-leg range (every flight out of FROM on the query day) is split
 * recursively and distributed across worker threads using work stealing.
 *
 * <p>The split is <em>hub-aware</em>. A first flight that lands in a hub (a large airport) has an enormous
 * second-leg window, so a naive even split by flight count leaves that single first leg to one worker while every
 * other worker idles on tiny ranges. Instead {@link RangeTask} splits by <em>estimated work</em>: each first leg
 * is weighted by the size of its second-leg window (1 for a flight that lands directly on the destination), prefix
 * sums give the balance point, and a single heavy first leg is further descended into partial second-leg slices so
 * its work is spread across workers. See {@link WorkModel}.
 *
 * <p>Dividing the space is valid because routes rooted at different unit-slices do not interact: each slice
 * contributes an independent count and an independent top-K, and the global top-10 is the best ten of the union
 * of slice top-10s (see {@link #merge}). Each slice runs {@link RouteSearch}, identical to the sequential solver,
 * so results are identical regardless of thread count or threshold.
 */
public final class ForkJoinSolver implements QuerySolver {
    private static final int CAPACITY = 10;

    private final Schedule schedule;
    private final Index index;
    private final int threshold;
    private final ForkJoinPool pool;
    private final int workerLanes;
    private volatile long[] lastThreadWork;
    private volatile long lastTotalWork;

    public ForkJoinSolver(Schedule schedule, Index index, int threads, int threshold) {
        assert threads >= 1 : "threads must be >= 1, got " + threads;
        assert threshold >= 1 : "threshold must be >= 1, got " + threshold;
        this.schedule = schedule;
        this.index = index;
        this.threshold = threshold;
        this.pool = new ForkJoinPool(
                threads,
                forkJoinPool -> {
                    java.util.concurrent.ForkJoinWorkerThread worker =
                            ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(forkJoinPool);
                    worker.setDaemon(true);
                    return worker;
                },
                null,
                false);
        this.workerLanes = threads + 1; // per pool worker plus a lane for any non-worker caller
    }

    @Override
    public QuerySolver.QueryResult solve(Query query) {
        int originAirport = query.fromId() >= 0 ? query.fromId() : this.schedule.airportId(query.from());
        int destinationAirport = query.toId() >= 0 ? query.toId() : this.schedule.airportId(query.to());
        assert originAirport >= 0 : "unknown origin airport in query " + query;
        assert destinationAirport >= 0 : "unknown destination airport in query " + query;

        int firstAllowedDeparture = query.day() * RouteSearch.MINUTES_PER_DAY;
        int lastAllowedDeparture = firstAllowedDeparture + RouteSearch.MINUTES_PER_DAY - 1;
        long originRange = this.index.directRange(originAirport, firstAllowedDeparture, lastAllowedDeparture);
        int start = Index.rangeFrom(originRange);
        int end = Index.rangeTo(originRange);

        long[] work = new long[this.workerLanes];
        WorkModel model = WorkModel.of(this.index, originAirport, destinationAirport, start, end);
        RangeTask task = RangeTask.rows(
                this.index, originAirport, destinationAirport, start, end, model, work, this.threshold);
        QuerySolver.QueryResult result = this.pool.invoke(task);
        this.lastThreadWork = work;
        long total = 0L;
        for (long w : work) {
            total += w;
        }
        this.lastTotalWork = total;
        return result;
    }

    @Override
    public long[] lastThreadWork() {
        long[] copy = this.lastThreadWork;
        return copy == null ? new long[0] : copy;
    }

    @Override
    public long lastTotalWork() {
        return this.lastTotalWork;
    }

    /**
     * Estimated work model over the first-leg range: each first leg is weighted by the size of its second-leg
     * window (the hub proxy) or by 1 when it lands directly on the destination, and prefix sums allow any
     * contiguous range of rows to be split into roughly equal-work halves in O(log n).
     */
    private static final class WorkModel {
        final int start;
        final long[] prefix;

        private WorkModel(int start, long[] prefix) {
            this.start = start;
            this.prefix = prefix;
        }

        static WorkModel of(Index index, int originAirport, int destinationAirport, int start, int end) {
            int[] originTo = index.directToOf(originAirport);
            long[] prefix = new long[end - start + 1];
            for (int f1 = start; f1 < end; f1++) {
                long work = rowWork(index, originAirport, originTo, destinationAirport, f1);
                prefix[f1 - start + 1] = prefix[f1 - start] + work;
            }
            return new WorkModel(start, prefix);
        }

        long rows(int r1, int r2) {
            return this.prefix[r2] - this.prefix[r1];
        }
    }

    private static long rowWork(Index index, int originAirport, int[] originTo, int destinationAirport, int f1) {
        if (originTo[f1] == destinationAirport) {
            return 1L;
        }
        long range = RouteSearch.secondLegRange(index, originAirport, f1);
        return (long) (Index.rangeTo(range) - Index.rangeFrom(range));
    }

    /**
     * A piece of the search space, either a contiguous range of first-leg rows {@code [f1Start, f1End)} scanned
     * fully, or (when {@code partial}) a sub-range {@code [f2Start, f2End)} of the second legs of the single row
     * {@code f1Start}. Internal nodes split a row range by work, or descend a single huge row into partial second
     * legs, and merge the two children.
     */
    private static final class RangeTask extends RecursiveTask<QuerySolver.QueryResult> {
        private final Index index;
        private final int originAirport;
        private final int destinationAirport;
        private final WorkModel model;
        private final int f1Start;
        private final int f1End;
        private final boolean partial;
        private final int f2Start;
        private final int f2End;
        private final int threshold;
        private final long[] work;

        private RangeTask(Index index, int originAirport, int destinationAirport, WorkModel model,
                          int f1Start, int f1End, boolean partial, int f2Start, int f2End, int threshold,
                          long[] work) {
            this.index = index;
            this.originAirport = originAirport;
            this.destinationAirport = destinationAirport;
            this.model = model;
            this.f1Start = f1Start;
            this.f1End = f1End;
            this.partial = partial;
            this.f2Start = f2Start;
            this.f2End = f2End;
            this.threshold = threshold;
            this.work = work;
        }

        static RangeTask rows(Index index, int originAirport, int destinationAirport,
                              int f1Start, int f1End, WorkModel model, long[] work, int threshold) {
            return new RangeTask(index, originAirport, destinationAirport, model,
                    f1Start, f1End, false, 0, 0, threshold, work);
        }

        static RangeTask partial(Index index, int originAirport, int destinationAirport, WorkModel model,
                                 int f1, int f2Start, int f2End, long[] work, int threshold) {
            return new RangeTask(index, originAirport, destinationAirport, model,
                    f1, f1 + 1, true, f2Start, f2End, threshold, work);
        }

        private int workerIndex() {
            Thread t = Thread.currentThread();
            if (t instanceof java.util.concurrent.ForkJoinWorkerThread worker) {
                int idx = worker.getPoolIndex();
                return (idx >= 0 && idx < this.work.length) ? idx : this.work.length - 1;
            }
            return this.work.length - 1;
        }

        private void account(long routes) {
            if (routes != 0L) {
                this.work[this.workerIndex()] += routes;
            }
        }

        @Override
        protected QuerySolver.QueryResult compute() {
            if (this.partial) {
                return computePartial();
            }

            int a = this.f1Start - this.model.start;
            int b = this.f1End - this.model.start;
            long work = this.model.rows(a, b);
            if (work <= this.threshold) {
                return leafRows();
            }
            if (this.f1End - this.f1Start == 1) {
                long range = RouteSearch.secondLegRange(this.index, this.originAirport, this.f1Start);
                RangeTask node = RangeTask.partial(this.index, this.originAirport, this.destinationAirport,
                        this.model, this.f1Start, Index.rangeFrom(range), Index.rangeTo(range),
                        this.work, this.threshold);
                return node.compute();
            }

            long leftTarget = this.model.prefix[a] + (work >>> 1) + 1;
            int lo = a + 1;
            int hi = b - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (this.model.prefix[mid] < leftTarget) {
                    lo = mid + 1;
                } else {
                    hi = mid;
                }
            }
            int m = lo <= a ? a + 1 : Math.min(lo, b - 1);
            int mid = this.model.start + m;

            RangeTask left = RangeTask.rows(this.index, this.originAirport, this.destinationAirport,
                    this.f1Start, mid, this.model, this.work, this.threshold);
            RangeTask right = RangeTask.rows(this.index, this.originAirport, this.destinationAirport,
                    mid, this.f1End, this.model, this.work, this.threshold);

            left.fork();
            QuerySolver.QueryResult rightResult = right.compute();
            QuerySolver.QueryResult leftResult = left.join();
            return merge(leftResult, rightResult);
        }

        private QuerySolver.QueryResult computePartial() {
            int span = this.f2End - this.f2Start;
            if (span <= this.threshold) {
                LocalTopK topK = new LocalTopK();
                long count = RouteSearch.searchSingleFirst(this.index, topK,
                        this.originAirport, this.destinationAirport, this.f1Start, this.f2Start, this.f2End);
                this.account(count);
                return new QuerySolver.QueryResult(count, topK.sorted());
            }

            int mid = this.f2Start + (span >>> 1);
            RangeTask left = RangeTask.partial(this.index, this.originAirport, this.destinationAirport,
                    this.model, this.f1Start, this.f2Start, mid, this.work, this.threshold);
            RangeTask right = RangeTask.partial(this.index, this.originAirport, this.destinationAirport,
                    this.model, this.f1Start, mid, this.f2End, this.work, this.threshold);

            left.fork();
            QuerySolver.QueryResult rightResult = right.compute();
            QuerySolver.QueryResult leftResult = left.join();
            return merge(leftResult, rightResult);
        }

        private QuerySolver.QueryResult leafRows() {
            LocalTopK topK = new LocalTopK();
            long count = RouteSearch.search(this.index, topK,
                    this.originAirport, this.destinationAirport, this.f1Start, this.f1End);
            this.account(count);
            return new QuerySolver.QueryResult(count, topK.sorted());
        }
    }

    /** Global top-K over the union of two child top-Ks; counts are additive. */
    private static QuerySolver.QueryResult merge(QuerySolver.QueryResult left, QuerySolver.QueryResult right) {
        long count = left.count() + right.count();

        int total = left.top().size() + right.top().size();
        Route[] candidates = new Route[total];
        int i = 0;
        for (QuerySolver.RouteRes res : left.top()) {
            candidates[i++] = Route.from(res);
        }
        for (QuerySolver.RouteRes res : right.top()) {
            candidates[i++] = Route.from(res);
        }

        Arrays.sort(candidates, Route.ORDERING);
        int kept = Math.min(CAPACITY, total);
        List<QuerySolver.RouteRes> top = new ArrayList<>(kept);
        for (int j = 0; j < kept; j++) {
            top.add(candidates[j].toResult());
        }
        return new QuerySolver.QueryResult(count, top);
    }

    /** Per-leaf bounded top-K backed by a {@link PriorityQueue} with the worst route at the head. */
    private static final class LocalTopK implements TopResult {
        private static final Comparator<Route> WORST_FIRST = Route.ORDERING.reversed();

        private final PriorityQueue<Route> worstFirst = new PriorityQueue<>(CAPACITY + 1, WORST_FIRST);

        @Override
        public int worstPrice() {
            return this.worstFirst.size() < CAPACITY
                    ? Integer.MAX_VALUE
                    : this.worstFirst.peek().price;
        }

        @Override
        public void offer(int flightId1, int flightId2, int flightId3, int price, int travelMinutes) {
            if (this.worstFirst.size() < CAPACITY) {
                this.worstFirst.add(new Route(price, travelMinutes, flightId1, flightId2, flightId3));
                return;
            }
            Route worst = this.worstFirst.peek();
            if (price > worst.price) {
                return;
            }
            Route candidate = new Route(price, travelMinutes, flightId1, flightId2, flightId3);
            if (candidate.compareTo(worst) < 0) {
                this.worstFirst.poll();
                this.worstFirst.add(candidate);
            }
        }

        List<QuerySolver.RouteRes> sorted() {
            Route[] copy = this.worstFirst.toArray(new Route[0]);
            Arrays.sort(copy, Route.ORDERING);
            List<QuerySolver.RouteRes> result = new ArrayList<>(copy.length);
            for (Route route : copy) {
                result.add(route.toResult());
            }
            return result;
        }
    }
}