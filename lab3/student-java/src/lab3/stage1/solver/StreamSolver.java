package lab3.stage1.solver;

import lab3.Schedule;
import lab3.stage1.Index;
import lab3.stage1.Query;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collector;
import java.util.stream.IntStream;

public final class StreamSolver implements QuerySolver, AutoCloseable {

    private final Schedule schedule;
    private final Index index;
    private final ForkJoinPool pool;
    private final int workerLanes;
    private final Collector<QuerySolver.QueryResult, Accumulator, QuerySolver.QueryResult> collector;

    private volatile long[] lastThreadWork;
    private volatile long lastTotalWork;

    public StreamSolver(Schedule schedule, Index index, int threads) {
        assert threads >= 1 : "threads must be >= 1, got " + threads;
        this.schedule = schedule;
        this.index = index;
        this.pool = new ForkJoinPool(threads);
        this.workerLanes = threads + 1; // per pool worker plus a lane for any non-worker caller
        this.collector = Collector.of(
                Accumulator::new,
                Accumulator::add,
                Accumulator::combine,
                Accumulator::finish
        );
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

        // Submitted on a worker of `pool`, the parallel stream inherits the pool's parallelism instead of
        // ForkJoinPool.commonPool(), so `--threads` controls the worker count.
        AtomicInteger shared = new AtomicInteger(Integer.MAX_VALUE);
        long[] work = new long[this.workerLanes];
        QuerySolver.QueryResult result = this.pool.submit(() ->
                IntStream.range(start, end)
                        .parallel()
                        .mapToObj(f1 -> this.processFirstFlight(
                                originAirport,
                                destinationAirport,
                                f1,
                                shared,
                                work
                        ))
                        .collect(this.collector)
        ).join();

        this.lastThreadWork = work;
        long total = 0L;
        for (long w : work) {
            total += w;
        }
        this.lastTotalWork = total;
        return result;
    }

    private QuerySolver.QueryResult processFirstFlight(
            int originAirport,
            int destinationAirport,
            int f1,
            AtomicInteger shared,
            long[] work
    ) {
        LocalTopK topK = new LocalTopK();
        long count = RouteSearch.search(
                this.index,
                topK,
                originAirport,
                destinationAirport,
                f1,
                f1 + 1,
                shared
        );
        if (shared.get() > topK.worstPrice()) {
            shared.set(topK.worstPrice());
        }
        work[Workers.laneIndex(work)] += count;
        return new QuerySolver.QueryResult(count, topK.sorted());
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

    static final class Accumulator {
        long count;
        private final PriorityQueue<Route> top = new PriorityQueue<>(
                LocalTopK.CAPACITY + 1,
                Route.ORDERING.reversed()
        );

        void add(QuerySolver.QueryResult partial) {
            this.count += partial.count();
            for (QuerySolver.RouteRes res : partial.top()) {
                this.offer(Route.from(res));
            }
        }

        Accumulator combine(Accumulator other) {
            this.count += other.count;
            for (Route route : other.top) {
                this.offer(route);
            }
            return this;
        }

        QuerySolver.QueryResult finish() {
            int size = Math.min(this.top.size(), LocalTopK.CAPACITY);
            Route[] sorted = this.top.toArray(new Route[0]);
            Arrays.sort(sorted, Route.ORDERING);
            List<QuerySolver.RouteRes> top = new ArrayList<>(Math.min(size, sorted.length));
            for (int i = 0; i < size && i < sorted.length; i++) {
                top.add(sorted[i].toResult());
            }
            return new QuerySolver.QueryResult(this.count, top);
        }

        private void offer(Route candidate) {
            if (this.top.size() < LocalTopK.CAPACITY) {
                this.top.add(candidate);
                return;
            }
            Route worst = this.top.peek();
            if (candidate.compareTo(worst) < 0) {
                this.top.poll();
                this.top.add(candidate);
            }
        }
    }
}