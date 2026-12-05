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
 * <p>Dividing the first-leg range is valid because routes rooted at different first flights do not interact:
 * each slice contributes an independent count and an independent top-K, and the global top-10 is the best ten of
 * the union of slice top-10s (see {@link #merge}). The search per slice is {@link RouteSearch}, identical to the
 * sequential solver, so results are identical regardless of thread count or threshold.
 */
public final class ForkJoinSolver implements QuerySolver {
    private static final int CAPACITY = 10;

    private final Schedule schedule;
    private final Index index;
    private final int threshold;
    private final ForkJoinPool pool;

    public ForkJoinSolver(Schedule schedule, Index index, int threads, int threshold) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads must be >= 1, got " + threads);
        }
        if (threshold < 1) {
            throw new IllegalArgumentException("threshold must be >= 1, got " + threshold);
        }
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
    }

    @Override
    public QuerySolver.QueryResult solve(Query query) {
        int originAirport = query.fromId() >= 0 ? query.fromId() : this.schedule.airportId(query.from());
        int destinationAirport = query.toId() >= 0 ? query.toId() : this.schedule.airportId(query.to());
        if (originAirport < 0 || destinationAirport < 0) {
            throw new IllegalArgumentException("unknown airport in query " + query);
        }

        int firstAllowedDeparture = query.day() * RouteSearch.MINUTES_PER_DAY;
        int lastAllowedDeparture = firstAllowedDeparture + RouteSearch.MINUTES_PER_DAY - 1;
        long originRange = this.index.directRange(originAirport, firstAllowedDeparture, lastAllowedDeparture);

        RangeTask task = new RangeTask(
                this.index, originAirport, destinationAirport,
                Index.rangeFrom(originRange), Index.rangeTo(originRange), this.threshold);
        return this.pool.invoke(task);
    }

    /** Leaves process a contiguous slice of first legs; internal nodes split and merge. */
    private static final class RangeTask extends RecursiveTask<QuerySolver.QueryResult> {
        private final Index index;
        private final int originAirport;
        private final int destinationAirport;
        private final int start;
        private final int end;
        private final int threshold;

        RangeTask(Index index, int originAirport, int destinationAirport, int start, int end, int threshold) {
            this.index = index;
            this.originAirport = originAirport;
            this.destinationAirport = destinationAirport;
            this.start = start;
            this.end = end;
            this.threshold = threshold;
        }

        @Override
        protected QuerySolver.QueryResult compute() {
            int size = this.end - this.start;
            if (size <= this.threshold) {
                LocalTopK topK = new LocalTopK();
                long count = RouteSearch.search(this.index, topK, this.originAirport, this.destinationAirport,
                        this.start, this.end);
                return new QuerySolver.QueryResult(count, topK.sorted());
            }

            int mid = this.start + (size >>> 1);
            RangeTask left = new RangeTask(this.index, this.originAirport, this.destinationAirport,
                    this.start, mid, this.threshold);
            RangeTask right = new RangeTask(this.index, this.originAirport, this.destinationAirport,
                    mid, this.end, this.threshold);

            left.fork();
            QuerySolver.QueryResult rightResult = right.compute();
            QuerySolver.QueryResult leftResult = left.join();
            return merge(leftResult, rightResult);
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