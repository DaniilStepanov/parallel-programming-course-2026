package lab3.stage1;

import lab3.Schedule;

import java.util.Arrays;

final class FlightIndex {
    private static final int FLIGHT_ID_BITS = 24;
    private static final long FLIGHT_ID_MASK = (1L << FLIGHT_ID_BITS) - 1;

    final int airportCount;

    final int[] originStart;
    final int[] originFlightId;
    final int[] originDeparture;
    final int[] originArrival;
    final int[] originDestination;
    final int[] originPrice;

    final int[] segmentStart;
    final int[] segmentFlightId;
    final int[] segmentDeparture;
    final int[] segmentArrival;
    final int[] segmentPrice;

    private FlightIndex(Schedule schedule) {
        int flightCount = schedule.nFlights;
        if (flightCount > FLIGHT_ID_MASK) throw new IllegalArgumentException("too many flights: " + flightCount);
        airportCount = schedule.nAirports;
        if ((long) airportCount * airportCount >= 1L << 23) throw new IllegalArgumentException("too many airports: " + airportCount);

        long[] originKeys = new long[flightCount];
        long[] segmentKeys = new long[flightCount];
        for (int flight = 0; flight < flightCount; flight++) {
            long departure = schedule.dep(flight);
            if (departure < 0 || departure >= 1 << 16) throw new IllegalArgumentException("departure out of range: " + departure);
            int origin = schedule.from(flight);
            int segment = origin * airportCount + schedule.to(flight);
            originKeys[flight] = (long) origin << 48 | departure << FLIGHT_ID_BITS | flight;
            segmentKeys[flight] = (long) segment << 40 | departure << FLIGHT_ID_BITS | flight;
        }
        Arrays.parallelSort(originKeys);
        Arrays.parallelSort(segmentKeys);

        originStart = new int[airportCount + 1];
        originFlightId = new int[flightCount];
        originDeparture = new int[flightCount];
        originArrival = new int[flightCount];
        originDestination = new int[flightCount];
        originPrice = new int[flightCount];
        for (int position = 0; position < flightCount; position++) {
            int flight = (int) (originKeys[position] & FLIGHT_ID_MASK);
            originStart[schedule.from(flight) + 1]++;
            originFlightId[position] = flight;
            originDeparture[position] = schedule.dep(flight);
            originArrival[position] = schedule.arr(flight);
            originDestination[position] = schedule.to(flight);
            originPrice[position] = schedule.price(flight);
        }
        accumulate(originStart);

        segmentStart = new int[airportCount * airportCount + 1];
        segmentFlightId = new int[flightCount];
        segmentDeparture = new int[flightCount];
        segmentArrival = new int[flightCount];
        segmentPrice = new int[flightCount];
        for (int position = 0; position < flightCount; position++) {
            int flight = (int) (segmentKeys[position] & FLIGHT_ID_MASK);
            segmentStart[schedule.from(flight) * airportCount + schedule.to(flight) + 1]++;
            segmentFlightId[position] = flight;
            segmentDeparture[position] = schedule.dep(flight);
            segmentArrival[position] = schedule.arr(flight);
            segmentPrice[position] = schedule.price(flight);
        }
        accumulate(segmentStart);
    }

    static FlightIndex build(Schedule schedule) {
        return new FlightIndex(schedule);
    }

    private static void accumulate(int[] starts) {
        for (int position = 1; position < starts.length; position++) starts[position] += starts[position - 1];
    }

    static int lowerBound(int[] values, int from, int to, int key) {
        while (from < to) {
            int middle = (from + to) >>> 1;
            if (values[middle] < key) from = middle + 1;
            else to = middle;
        }
        return from;
    }
}
