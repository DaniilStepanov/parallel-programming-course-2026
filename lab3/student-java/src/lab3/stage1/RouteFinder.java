package lab3.stage1;

final class RouteFinder {
    static final int MINUTES_PER_DAY = 1440;
    static final int MIN_CONNECTION_MINUTES = 60;
    static final int MAX_CONNECTION_MINUTES = 360;

    private final FlightIndex index;
    private final int origin;
    private final int destination;
    final int firstStart;
    final int firstEnd;

    RouteFinder(FlightIndex index, int origin, int destination, int day) {
        this.index = index;
        this.origin = origin;
        this.destination = destination;
        int from = index.originStart[origin], to = index.originStart[origin + 1];
        firstStart = FlightIndex.lowerBound(index.originDeparture, from, to, day * MINUTES_PER_DAY);
        firstEnd = FlightIndex.lowerBound(index.originDeparture, firstStart, to, (day + 1) * MINUTES_PER_DAY);
    }

    int connectionStart(int previous) {
        int airport = index.originDestination[previous];
        if (airport == destination || airport == origin) return 0;
        return FlightIndex.lowerBound(index.originDeparture, index.originStart[airport], index.originStart[airport + 1],
                index.originArrival[previous] + MIN_CONNECTION_MINUTES);
    }

    int connectionEnd(int previous) {
        int airport = index.originDestination[previous];
        if (airport == destination || airport == origin) return 0;
        return FlightIndex.lowerBound(index.originDeparture, index.originStart[airport], index.originStart[airport + 1],
                index.originArrival[previous] + MAX_CONNECTION_MINUTES + 1);
    }

    void searchFirstFlights(int from, int to, RouteCollector collector) {
        addDirectRoutes(from, to, collector);
        for (int first = from; first < to; first++)
            searchConnections(first, connectionStart(first), connectionEnd(first), collector);
    }

    void addDirectRoutes(int from, int to, RouteCollector collector) {
        for (int first = from; first < to; first++) {
            if (index.originDestination[first] != destination) continue;
            collector.addRoute(index.originPrice[first], index.originArrival[first] - index.originDeparture[first],
                    index.originFlightId[first], RouteCollector.NO_FLIGHT, RouteCollector.NO_FLIGHT);
        }
    }

    void searchConnections(int first, int from, int to, RouteCollector collector) {
        int transferAirport = index.originDestination[first];
        int firstDeparture = index.originDeparture[first];
        int firstPrice = index.originPrice[first];
        int firstFlight = index.originFlightId[first];
        for (int second = from; second < to; second++) {
            int secondAirport = index.originDestination[second];
            int priceSoFar = firstPrice + index.originPrice[second];
            if (secondAirport == destination) {
                collector.addRoute(priceSoFar, index.originArrival[second] - firstDeparture,
                        firstFlight, index.originFlightId[second], RouteCollector.NO_FLIGHT);
                continue;
            }
            if (secondAirport == origin || secondAirport == transferAirport) continue;
            int segment = secondAirport * index.airportCount + destination;
            int segmentFrom = index.segmentStart[segment], segmentTo = index.segmentStart[segment + 1];
            int secondArrival = index.originArrival[second];
            int thirdStart = FlightIndex.lowerBound(index.segmentDeparture, segmentFrom, segmentTo, secondArrival + MIN_CONNECTION_MINUTES);
            int thirdEnd = FlightIndex.lowerBound(index.segmentDeparture, thirdStart, segmentTo, secondArrival + MAX_CONNECTION_MINUTES + 1);
            collector.countRoutes(thirdEnd - thirdStart);
            int secondFlight = index.originFlightId[second];
            for (int third = thirdStart; third < thirdEnd; third++)
                collector.offer(priceSoFar + index.segmentPrice[third], index.segmentArrival[third] - firstDeparture,
                        firstFlight, secondFlight, index.segmentFlightId[third]);
        }
    }
}
