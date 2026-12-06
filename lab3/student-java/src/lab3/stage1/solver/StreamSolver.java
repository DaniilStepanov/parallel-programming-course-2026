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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collector;
import java.util.stream.IntStream;

/**
 * Parallel solver built purely on the Java Stream API. A single query is parallelised inside {@link #solve} by
 * treating every first flight of the (already day-filtered) origin range as one independent unit of work, mapped
 * over a {@link IntStream#range parallel} stream and combined by a specialised mutable {@link Collector}.
 *
 * <p>Because routes rooted at different first flights never interact, each unit produces an independent
 * count and an independent top-10, and the global result is their aggregation. The business logic of every unit
 * is {@link RouteSearch#search}, the exact same code the {@link SequentialQuerySolver} uses for the whole range,
 * so results are identical to the reference solver regardless of parallelism.
 *
 * <p>Parallelism is hosted on a dedicated {@link ForkJoinPool} (created once per solver instance, reused for
 * every query, never one per query and never one per stream stage). The {@code --threads} CLI value becomes that
 * pool&rsquo;s parallelism, so the number of worker threads is fully under caller control and the common pool is
 * never used unconditionally.
 */
public final class StreamSolver implements QuerySolver, AutoCloseable {
    private static final int CAPACITY = 10;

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

        // region Run the parallel stream inside our dedicated pool. Any parallel stream evaluated on a thread
        // that is itself a worker of `pool` inherits that pool's parallelism, so submitting the stream here
        // forces it to use `pool` and its thread count instead of ForkJoinPool.commonPool().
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
        // endregion

        this.lastThreadWork = work;
        long total = 0L;
        for (long w : work) {
            total += w;
        }
        this.lastTotalWork = total;
        return result;
    }

    /**
     * Fully processes one first flight {@code f1}: enumerates its direct, two-leg and three-leg routes with
     * {@link RouteSearch#search} over the single-row range {@code [f1, f1+1)}. Produces a bounded local top-10 and
     * a count without materialising all routes. The shared worst price lets any unit prune against the tightest
     * global bound found so far.
     */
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
        work[this.workerIndex()] += count;
        return new QuerySolver.QueryResult(count, topK.sorted());
    }

    /** Lane of the thread currently running this unit: a pool worker's index, or the last lane for a caller. */
    private int workerIndex() {
        Thread t = Thread.currentThread();
        if (t instanceof java.util.concurrent.ForkJoinWorkerThread worker) {
            int idx = worker.getPoolIndex();
            return (idx >= 0 && idx < this.workerLanes) ? idx : this.workerLanes - 1;
        }
        return this.workerLanes - 1;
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
     * Mutable accumulator used by the {@link Collector}: a {@code long} count and a bounded worst-first top-10
     * of {@link Route}s. Created afresh by each parallel worker (no shared mutable state across workers), merged
     * pair-wise by {@link #combine}, and collapsed to a single {@code QueryResult} by {@link #finish}.
     */
    static final class Accumulator {
        long count;
        private final PriorityQueue<Route> top = new PriorityQueue<>(
                StreamSolver.CAPACITY + 1,
                Route.ORDERING.reversed()
        );

        /** Add one partial result: add its count and fold each kept route into the bounded top-10. */
        void add(QuerySolver.QueryResult partial) {
            this.count += partial.count();
            for (QuerySolver.RouteRes res : partial.top()) {
                this.offer(Route.from(res));
            }
        }

        /** Merge another accumulator (associative, order-independent). */
        Accumulator combine(Accumulator other) {
            this.count += other.count;
            for (Route route : other.top) {
                this.offer(route);
            }
            return this;
        }

        /** Produce the final result: sorted top up to 10 and the summed count. */
        QuerySolver.QueryResult finish() {
            int size = Math.min(this.top.size(), StreamSolver.CAPACITY);
            Route[] sorted = this.top.toArray(new Route[0]);
            Arrays.sort(sorted, Route.ORDERING);
            List<QuerySolver.RouteRes> top = new ArrayList<>(Math.min(size, sorted.length));
            for (int i = 0; i < size && i < sorted.length; i++) {
                top.add(sorted[i].toResult());
            }
            return new QuerySolver.QueryResult(this.count, top);
        }

        /** Keep only the best ten routes seen so far; the worst is at the head of the queue. */
        private void offer(Route candidate) {
            if (this.top.size() < StreamSolver.CAPACITY) {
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

    /** Per-unit bounded top-K sink with the worst route at the head (used to prune during {@link RouteSearch}). */
    private static final class LocalTopK implements TopResult {
        private static final Comparator<Route> WORST_FIRST = Route.ORDERING.reversed();

        private final PriorityQueue<Route> worstFirst = new PriorityQueue<>(
                StreamSolver.CAPACITY + 1,
                LocalTopK.WORST_FIRST
        );

        @Override
        public int worstPrice() {
            return this.worstFirst.size() < StreamSolver.CAPACITY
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
            if (this.worstFirst.size() < StreamSolver.CAPACITY) {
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