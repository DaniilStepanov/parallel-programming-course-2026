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
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Parallel solver built on a dedicated {@link ForkJoinPool} and {@link RecursiveTask}. Requests are still solved
 * one at a time; within a single request the first-leg range (every flight out of FROM on the query day) is split
 * recursively and distributed across worker threads using work stealing.
 *
 * <p>The first-leg range is divided purely by <em>count</em>: ranges are split at the midpoint, and only once a
 * sub-range is a single first flight is that flight's second-leg range (a separate, possibly large window) split
 * into chunked {@link SecondRangeTask} leaves down to {@code threshold}. Because routes rooted at different
 * unit-slices never interact, each slice contributes an independent count and an independent top-K, and the
 * global top-K is the best ten of the union of slice top-Ks (see {@link #merge}). Every unit runs
 * {@link RouteSearch}, identical to the sequential solver, so results are identical regardless of thread count.
 *
 * <p>A single {@link AtomicInteger} worst price is shared across all leaves of one query: as soon as any worker
 * finds a cheap route, every {@link RouteSearch} call prunes third legs against that tighter bound. The bound
 * only ever shrinks and never goes below the true global worst, so it can never cause a top-K route to be
 * dropped. This is the main algorithmic win over a per-slice bound alone.
 */
public final class ForkJoinSolver implements QuerySolver, AutoCloseable {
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
        this.pool = new ForkJoinPool(threads);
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
        AtomicInteger shared = new AtomicInteger(Integer.MAX_VALUE);
        FirstLegTask task = new FirstLegTask(
                this.index,
                originAirport,
                destinationAirport,
                start,
                end,
                this.threshold,
                shared,
                work
        );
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

    /** Releases the dedicated pool's threads. Safe to call once no more queries will be issued. */
    @Override
    public void close() {
        this.pool.shutdown();
    }

    /**
     * A contiguous range of first-leg rows {@code [f1Start, f1End)}. Split by row count at the midpoint; a range
     * of exactly one first flight is forwarded to a {@link SecondRangeTask} over that flight's second-leg window.
     */
    private static final class FirstLegTask extends RecursiveTask<QuerySolver.QueryResult> {
        private final Index index;
        private final int originAirport;
        private final int destinationAirport;
        private final int f1Start;
        private final int f1End;
        private final int threshold;
        private final AtomicInteger shared;
        private final long[] work;

        private FirstLegTask(
                Index index,
                int originAirport,
                int destinationAirport,
                int f1Start,
                int f1End,
                int threshold,
                AtomicInteger shared,
                long[] work
        ) {
            this.index = index;
            this.originAirport = originAirport;
            this.destinationAirport = destinationAirport;
            this.f1Start = f1Start;
            this.f1End = f1End;
            this.threshold = threshold;
            this.shared = shared;
            this.work = work;
        }

        private int workerIndex() {
            Thread t = Thread.currentThread();
            if (t instanceof java.util.concurrent.ForkJoinWorkerThread worker) {
                int idx = worker.getPoolIndex();
                return (idx >= 0 && idx < this.work.length) ? idx : this.work.length - 1;
            }
            return this.work.length - 1;
        }

        @Override
        protected QuerySolver.QueryResult compute() {
            int span = this.f1End - this.f1Start;
            if (span == 1) {
                int firstTo = this.index.directToOf(this.originAirport)[this.f1Start];
                if (firstTo == this.destinationAirport) {
                    // One-flight route for this first leg.
                    long range = RouteSearch.secondLegRange(this.index, this.originAirport, this.f1Start);
                    LocalTopK topK = new LocalTopK();
                    long count = RouteSearch.searchSingleFirst(
                            this.index,
                            topK,
                            this.originAirport,
                            this.destinationAirport,
                            this.f1Start,
                            Index.rangeFrom(range),
                            Index.rangeTo(range),
                            this.shared
                    );
                    this.account(count);
                    this.share(topK);
                    return new QuerySolver.QueryResult(count, topK.sorted());
                }
                long secondRange = RouteSearch.secondLegRange(this.index, this.originAirport, this.f1Start);
                SecondRangeTask node = new SecondRangeTask(
                        this.index,
                        this.originAirport,
                        this.destinationAirport,
                        this.f1Start,
                        Index.rangeFrom(secondRange),
                        Index.rangeTo(secondRange),
                        this.threshold,
                        this.shared,
                        this.work
                );
                return node.compute();
            }

            int mid = this.f1Start + (span >>> 1);
            FirstLegTask left = new FirstLegTask(
                    this.index,
                    this.originAirport,
                    this.destinationAirport,
                    this.f1Start,
                    mid,
                    this.threshold,
                    this.shared,
                    this.work
            );
            FirstLegTask right = new FirstLegTask(
                    this.index,
                    this.originAirport,
                    this.destinationAirport,
                    mid,
                    this.f1End,
                    this.threshold,
                    this.shared,
                    this.work
            );

            left.fork();
            QuerySolver.QueryResult rightResult = right.compute();
            QuerySolver.QueryResult leftResult = left.join();
            return ForkJoinSolver.merge(leftResult, rightResult);
        }

        private void account(long routes) {
            if (routes != 0L) {
                this.work[this.workerIndex()] += routes;
            }
        }

        /** Publish this leaf's worst price so every other leaf can prune against the tightest bound so far. */
        private void share(LocalTopK topK) {
            int worst = topK.worstPrice();
            int current = this.shared.get();
            while (worst < current && !this.shared.compareAndSet(current, worst)) {
                current = this.shared.get();
            }
        }
    }

    private static final class SecondRangeTask extends RecursiveTask<QuerySolver.QueryResult> {
        private final Index index;
        private final int originAirport;
        private final int destinationAirport;
        private final int f1;
        private final int f2Start;
        private final int f2End;
        private final int threshold;
        private final AtomicInteger shared;
        private final long[] work;

        private SecondRangeTask(
                Index index,
                int originAirport,
                int destinationAirport,
                int f1,
                int f2Start,
                int f2End,
                int threshold,
                AtomicInteger shared,
                long[] work
        ) {
            this.index = index;
            this.originAirport = originAirport;
            this.destinationAirport = destinationAirport;
            this.f1 = f1;
            this.f2Start = f2Start;
            this.f2End = f2End;
            this.threshold = threshold;
            this.shared = shared;
            this.work = work;
        }

        private int workerIndex() {
            Thread t = Thread.currentThread();
            if (t instanceof java.util.concurrent.ForkJoinWorkerThread worker) {
                int idx = worker.getPoolIndex();
                return (idx >= 0 && idx < this.work.length) ? idx : this.work.length - 1;
            }
            return this.work.length - 1;
        }

        @Override
        protected QuerySolver.QueryResult compute() {
            int span = this.f2End - this.f2Start;
            if (span <= this.threshold) {
                LocalTopK topK = new LocalTopK();
                long count = RouteSearch.searchSingleFirst(
                        this.index,
                        topK,
                        this.originAirport,
                        this.destinationAirport,
                        this.f1,
                        this.f2Start,
                        this.f2End,
                        this.shared
                );
                this.account(count);
                this.share(topK);
                return new QuerySolver.QueryResult(count, topK.sorted());
            }

            int mid = this.f2Start + (span >>> 1);
            SecondRangeTask left = new SecondRangeTask(
                    this.index,
                    this.originAirport,
                    this.destinationAirport,
                    this.f1,
                    this.f2Start,
                    mid,
                    this.threshold,
                    this.shared,
                    this.work
            );
            SecondRangeTask right = new SecondRangeTask(
                    this.index,
                    this.originAirport,
                    this.destinationAirport,
                    this.f1,
                    mid,
                    this.f2End,
                    this.threshold,
                    this.shared,
                    this.work
            );

            left.fork();
            QuerySolver.QueryResult rightResult = right.compute();
            QuerySolver.QueryResult leftResult = left.join();
            return ForkJoinSolver.merge(leftResult, rightResult);
        }

        private void account(long routes) {
            if (routes != 0L) {
                this.work[this.workerIndex()] += routes;
            }
        }

        /** Publish this leaf's worst price so every other leaf can prune against the tightest bound so far. */
        private void share(LocalTopK topK) {
            int worst = topK.worstPrice();
            int current = this.shared.get();
            while (worst < current && !this.shared.compareAndSet(current, worst)) {
                current = this.shared.get();
            }
        }
    }

    /** Global top-K over the union of two child top-Ks; counts are additive. */
    private static QuerySolver.QueryResult merge(
            QuerySolver.QueryResult left,
            QuerySolver.QueryResult right
    ) {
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
        int kept = Math.min(ForkJoinSolver.CAPACITY, total);
        List<QuerySolver.RouteRes> top = new ArrayList<>(kept);
        for (int j = 0; j < kept; j++) {
            top.add(candidates[j].toResult());
        }
        return new QuerySolver.QueryResult(count, top);
    }

    /** Per-leaf bounded top-K backed by a {@link PriorityQueue} with the worst route at the head. */
    private static final class LocalTopK implements TopResult {
        private static final Comparator<Route> WORST_FIRST = Route.ORDERING.reversed();

        private final PriorityQueue<Route> worstFirst = new PriorityQueue<>(
                ForkJoinSolver.CAPACITY + 1,
                LocalTopK.WORST_FIRST
        );

        @Override
        public int worstPrice() {
            return this.worstFirst.size() < ForkJoinSolver.CAPACITY
                    ? Integer.MAX_VALUE
                    : this.worstFirst.peek().price;
        }

        @Override
        public void offer(
                int flightId1,
                int flightId2,
                int flightId3,
                int price,
                int travelMinutes
        ) {
            if (this.worstFirst.size() < ForkJoinSolver.CAPACITY) {
                this.worstFirst.add(new Route(
                        price,
                        travelMinutes,
                        flightId1,
                        flightId2,
                        flightId3
                ));
                return;
            }
            Route worst = this.worstFirst.peek();
            if (price > worst.price) {
                return;
            }
            Route candidate = new Route(
                    price,
                    travelMinutes,
                    flightId1,
                    flightId2,
                    flightId3
            );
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