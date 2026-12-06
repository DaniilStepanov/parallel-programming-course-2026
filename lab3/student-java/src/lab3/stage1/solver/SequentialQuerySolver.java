package lab3.stage1.solver;

import lab3.Schedule;
import lab3.stage1.Index;
import lab3.stage1.Query;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Sequential solver: single-threaded search over routes of 1 to 3 consecutive flights. This is the correctness
 * baseline for all parallel solvers. The route search itself lives in {@link RouteSearch}; this class supplies
 * the fixed-size top-K sink and drives the full first-leg range.
 */
public final class SequentialQuerySolver implements QuerySolver {
    private static final int CAPACITY = 10;

    private final Schedule schedule;
    private final Index index;
    private volatile long lastTotalWork;

    public SequentialQuerySolver(Schedule schedule, Index index) {
        this.schedule = schedule;
        this.index = index;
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
        TopK topK = new TopK();
        long count = RouteSearch.search(
                this.index,
                topK,
                originAirport,
                destinationAirport,
                Index.rangeFrom(originRange),
                Index.rangeTo(originRange)
        );

        this.lastTotalWork = count;
        return new QuerySolver.QueryResult(count, topK.sorted());
    }

    @Override
    public long[] lastThreadWork() {
        return new long[]{this.lastTotalWork};
    }

    @Override
    public long lastTotalWork() {
        return this.lastTotalWork;
    }

    /** Fixed-size holder for the ten cheapest routes; exposes the current worst price for pruning. */
    private static final class TopK implements TopResult {
        private final Route[] top = new Route[SequentialQuerySolver.CAPACITY];
        private int size = 0;
        private int worstIndex = 0;

        @Override
        public int worstPrice() {
            return this.size == SequentialQuerySolver.CAPACITY
                    ? this.top[this.worstIndex].price
                    : Integer.MAX_VALUE;
        }

        @Override
        public void offer(
                int flightId1,
                int flightId2,
                int flightId3,
                int price,
                int travelMinutes
        ) {
            if (this.size == SequentialQuerySolver.CAPACITY
                    && price > this.top[this.worstIndex].price) {
                return;
            }
            Route route = new Route(
                    price,
                    travelMinutes,
                    flightId1,
                    flightId2,
                    flightId3
            );
            if (this.size < SequentialQuerySolver.CAPACITY) {
                this.top[this.size++] = route;
                if (this.size == SequentialQuerySolver.CAPACITY) {
                    this.recalculateWorst();
                }
            } else if (route.compareTo(this.top[this.worstIndex]) < 0) {
                this.top[this.worstIndex] = route;
                this.recalculateWorst();
            }
        }

        List<QuerySolver.RouteRes> sorted() {
            Route[] copy = Arrays.copyOf(this.top, this.size);
            Arrays.sort(copy);
            List<QuerySolver.RouteRes> result = new ArrayList<>(copy.length);
            for (Route route : copy) {
                result.add(route.toResult());
            }
            return result;
        }

        private void recalculateWorst() {
            int worstIndex = 0;
            for (int i = 1; i < this.size; i++) {
                if (this.top[i].compareTo(this.top[worstIndex]) > 0) {
                    worstIndex = i;
                }
            }
            this.worstIndex = worstIndex;
        }
    }
}