package lab3.stage1;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Sequential solver: single-threaded DFS over routes of 1 to 3 consecutive flights. This is the correctness
 * baseline for all parallel solvers.
 */
public final class SequentialQuerySolver implements QuerySolver {
    private static final int MINUTES_PER_DAY = 1440;
    private static final int MIN_TRANSFER_MINUTES = 60;
    private static final int MAX_TRANSFER_MINUTES = 360;
    private static final int MAX_FLIGHTS = 3;

    private final Schedule schedule;
    private final Index index;

    private long routeCount;
    private TopK topK;
    private int destinationAirport;
    private boolean[] visited;
    private final int[] currentFlightIds = new int[MAX_FLIGHTS];

    public SequentialQuerySolver(Schedule schedule, Index index) {
        this.schedule = schedule;
        this.index = index;
    }

    @Override
    public QuerySolver.QueryResult solve(Query query) {
        int originAirport = this.schedule.airportId(query.from());
        this.destinationAirport = this.schedule.airportId(query.to());
        if (originAirport < 0 || this.destinationAirport < 0) {
            throw new IllegalArgumentException("unknown airport in query " + query);
        }

        this.routeCount = 0L;
        this.topK = new TopK();
        this.visited = new boolean[this.schedule.nAirports];
        this.visited[originAirport] = true;

        int firstAllowedDeparture = query.day() * MINUTES_PER_DAY;
        int lastAllowedDeparture = (query.day() + 1) * MINUTES_PER_DAY - 1;

        int[] departures = this.index.departures[originAirport];
        int[] arrivals = this.index.arrivals[originAirport];
        int[] destinations = this.index.destinations[originAirport];
        int[] prices = this.index.prices[originAirport];

        int startIndex = Index.lowerBound(departures, firstAllowedDeparture);
        for (int flight = startIndex; flight < departures.length; flight++) {
            int departureMinute = departures[flight];
            if (departureMinute > lastAllowedDeparture) {
                break;
            }

            int nextAirport = destinations[flight];
            if (this.visited[nextAirport]) {
                continue;
            }

            this.currentFlightIds[0] = this.index.flightIds[originAirport][flight];
            int price = prices[flight];
            int arrivalMinute = arrivals[flight];

            this.visited[nextAirport] = true;
            if (nextAirport == this.destinationAirport) {
                this.finalizeRoute(1, price, arrivalMinute, departureMinute);
            } else {
                this.extend(1, nextAirport, price, arrivalMinute, departureMinute);
            }
            this.visited[nextAirport] = false;
        }

        return new QuerySolver.QueryResult(this.routeCount, this.topK.sorted());
    }

    private void extend(int flightCount, int currentAirport, int price, int previousArrival, int firstDeparture) {
        if (flightCount >= MAX_FLIGHTS) {
            return;
        }

        int earliestDeparture = previousArrival + MIN_TRANSFER_MINUTES;
        int latestDeparture = previousArrival + MAX_TRANSFER_MINUTES;

        int[] departures = this.index.departures[currentAirport];
        int[] arrivals = this.index.arrivals[currentAirport];
        int[] destinations = this.index.destinations[currentAirport];
        int[] prices = this.index.prices[currentAirport];
        int[] flightIds = this.index.flightIds[currentAirport];

        int startIndex = Index.lowerBound(departures, earliestDeparture);
        for (int flight = startIndex; flight < departures.length; flight++) {
            int departureMinute = departures[flight];
            if (departureMinute > latestDeparture) {
                break;
            }

            int nextAirport = destinations[flight];
            if (this.visited[nextAirport]) {
                continue;
            }

            this.currentFlightIds[flightCount] = flightIds[flight];
            int newPrice = price + prices[flight];
            int arrivalMinute = arrivals[flight];

            this.visited[nextAirport] = true;
            if (nextAirport == this.destinationAirport) {
                this.finalizeRoute(flightCount + 1, newPrice, arrivalMinute, firstDeparture);
            } else if (flightCount + 1 < MAX_FLIGHTS) {
                this.extend(flightCount + 1, nextAirport, newPrice, arrivalMinute, firstDeparture);
            }
            this.visited[nextAirport] = false;
        }
    }

    private void finalizeRoute(int flightCount, int price, int arrivalMinute, int firstDeparture) {
        this.routeCount++;
        int travelMinutes = arrivalMinute - firstDeparture;
        this.topK.offer(this.currentFlightIds, flightCount, price, travelMinutes);
    }

    /** Bounded max-heap of the ten cheapest routes, with the worst on top so it can be dropped cheaply. */
    private static final class TopK {
        private static final int CAPACITY = 10;
        private static final Comparator<QuerySolver.RouteRes> ASCENDING = (left, right) -> {
            if (left.price() != right.price()) {
                return Integer.compare(left.price(), right.price());
            }
            if (left.time() != right.time()) {
                return Integer.compare(left.time(), right.time());
            }
            int common = Math.min(left.flightIds().length, right.flightIds().length);
            for (int i = 0; i < common; i++) {
                if (left.flightIds()[i] != right.flightIds()[i]) {
                    return Integer.compare(left.flightIds()[i], right.flightIds()[i]);
                }
            }
            return Integer.compare(left.flightIds().length, right.flightIds().length);
        };

        private final PriorityQueue<QuerySolver.RouteRes> worstFirst =
                new PriorityQueue<>(CAPACITY + 1, ASCENDING.reversed());

        void offer(int[] flightIds, int count, int price, int travelMinutes) {
            if (this.worstFirst.size() < CAPACITY) {
                this.worstFirst.add(
                        new QuerySolver.RouteRes(price, travelMinutes, Arrays.copyOf(flightIds, count)));
                return;
            }

            QuerySolver.RouteRes worst = this.worstFirst.peek();
            if (SequentialQuerySolver.TopK.isBetter(worst, flightIds, count, price, travelMinutes)) {
                this.worstFirst.poll();
                this.worstFirst.add(
                        new QuerySolver.RouteRes(price, travelMinutes, Arrays.copyOf(flightIds, count)));
            }
        }

        private static boolean isBetter(
                QuerySolver.RouteRes other, int[] flightIds, int count, int price, int travelMinutes) {
            if (price != other.price()) {
                return price < other.price();
            }
            if (travelMinutes != other.time()) {
                return travelMinutes < other.time();
            }
            int common = Math.min(count, other.flightIds().length);
            for (int i = 0; i < common; i++) {
                if (flightIds[i] != other.flightIds()[i]) {
                    return flightIds[i] < other.flightIds()[i];
                }
            }
            return count < other.flightIds().length;
        }

        List<QuerySolver.RouteRes> sorted() {
            List<QuerySolver.RouteRes> list = new ArrayList<>(this.worstFirst);
            list.sort(ASCENDING);
            return list;
        }
    }
}
