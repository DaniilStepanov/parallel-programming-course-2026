package lab3.stage1.solver;

import lab3.Schedule;
import lab3.stage1.Index;
import lab3.stage1.Query;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;
import java.util.concurrent.atomic.AtomicInteger;

public final class ForkJoinSolver implements QuerySolver, AutoCloseable {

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

    @Override
    public void close() {
        this.pool.shutdown();
    }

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
                    Workers.account(count, this.work);
                    Workers.share(topK, this.shared);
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
                Workers.account(count, this.work);
                Workers.share(topK, this.shared);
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
    }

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
        int kept = Math.min(LocalTopK.CAPACITY, total);
        List<QuerySolver.RouteRes> top = new ArrayList<>(kept);
        for (int j = 0; j < kept; j++) {
            top.add(candidates[j].toResult());
        }
        return new QuerySolver.QueryResult(count, top);
    }
}