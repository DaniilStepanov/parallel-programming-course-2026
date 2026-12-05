package lab3.stage1;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Per-airport flight index built once before any query. For every airport it holds parallel arrays of its
 * departing flights, sorted by departure minute, so connecting flights can be found by binary search.
 */
final class Index {
    final int[][] flightIds;
    final int[][] departures;
    final int[][] arrivals;
    final int[][] destinations;
    final int[][] prices;

    Index(Schedule schedule) {
        int airportCount = schedule.nAirports;
        @SuppressWarnings("unchecked")
        List<Integer>[] flightsPerAirport = new List[airportCount];
        for (int airport = 0; airport < airportCount; airport++) {
            flightsPerAirport[airport] = new ArrayList<>();
        }
        for (int flight = 0; flight < schedule.nFlights; flight++) {
            flightsPerAirport[schedule.from(flight)].add(flight);
        }

        this.flightIds = new int[airportCount][];
        this.departures = new int[airportCount][];
        this.arrivals = new int[airportCount][];
        this.destinations = new int[airportCount][];
        this.prices = new int[airportCount][];

        for (int airport = 0; airport < airportCount; airport++) {
            List<Integer> flights = flightsPerAirport[airport];
            flights.sort(Comparator.comparingInt(schedule::dep));

            int size = flights.size();
            int[] ids = new int[size];
            int[] deps = new int[size];
            int[] arrs = new int[size];
            int[] tos = new int[size];
            int[] prs = new int[size];

            for (int i = 0; i < size; i++) {
                int flightId = flights.get(i);
                ids[i] = flightId;
                deps[i] = schedule.dep(flightId);
                arrs[i] = schedule.arr(flightId);
                tos[i] = schedule.to(flightId);
                prs[i] = schedule.price(flightId);
            }

            this.flightIds[airport] = ids;
            this.departures[airport] = deps;
            this.arrivals[airport] = arrs;
            this.destinations[airport] = tos;
            this.prices[airport] = prs;
        }
    }

    /** Index of the first value in the sorted array that is >= {@code lowerLimit}. */
    static int lowerBound(int[] sortedValues, int lowerLimit) {
        int low = 0;
        int high = sortedValues.length;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (sortedValues[middle] < lowerLimit) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }
}