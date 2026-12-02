package lab3.stage1;

import java.util.ArrayList;
import java.util.List;

final class RouteCollector {
    static final int TOP_SIZE = 10;
    static final int NO_FLIGHT = -1;

    private long routeCount;
    private int size;
    private final int[] prices = new int[TOP_SIZE];
    private final int[] durations = new int[TOP_SIZE];
    private final int[] firstFlights = new int[TOP_SIZE];
    private final int[] secondFlights = new int[TOP_SIZE];
    private final int[] thirdFlights = new int[TOP_SIZE];

    long routeCount() {
        return routeCount;
    }

    void countRoutes(long count) {
        routeCount += count;
    }

    void addRoute(int price, int duration, int firstFlight, int secondFlight, int thirdFlight) {
        routeCount++;
        offer(price, duration, firstFlight, secondFlight, thirdFlight);
    }

    void offer(int price, int duration, int firstFlight, int secondFlight, int thirdFlight) {
        if (size == TOP_SIZE && price > prices[TOP_SIZE - 1]) return;
        int position = size;
        while (position > 0 && isBetter(price, duration, firstFlight, secondFlight, thirdFlight, position - 1)) position--;
        if (position == TOP_SIZE) return;
        int lastToMove = Math.min(size, TOP_SIZE - 1);
        for (int target = lastToMove; target > position; target--) copy(target - 1, target);
        prices[position] = price;
        durations[position] = duration;
        firstFlights[position] = firstFlight;
        secondFlights[position] = secondFlight;
        thirdFlights[position] = thirdFlight;
        if (size < TOP_SIZE) size++;
    }

    void merge(RouteCollector other) {
        routeCount += other.routeCount;
        for (int position = 0; position < other.size; position++)
            offer(other.prices[position], other.durations[position], other.firstFlights[position],
                    other.secondFlights[position], other.thirdFlights[position]);
    }

    List<String> topLines() {
        List<String> lines = new ArrayList<>(size);
        for (int position = 0; position < size; position++) {
            StringBuilder line = new StringBuilder().append(prices[position]).append(' ').append(durations[position])
                    .append(' ').append(firstFlights[position]);
            if (secondFlights[position] != NO_FLIGHT) line.append('-').append(secondFlights[position]);
            if (thirdFlights[position] != NO_FLIGHT) line.append('-').append(thirdFlights[position]);
            lines.add(line.toString());
        }
        return lines;
    }

    private boolean isBetter(int price, int duration, int firstFlight, int secondFlight, int thirdFlight, int position) {
        if (price != prices[position]) return price < prices[position];
        if (duration != durations[position]) return duration < durations[position];
        if (firstFlight != firstFlights[position]) return firstFlight < firstFlights[position];
        if (secondFlight != secondFlights[position]) return secondFlight < secondFlights[position];
        return thirdFlight < thirdFlights[position];
    }

    private void copy(int from, int to) {
        prices[to] = prices[from];
        durations[to] = durations[from];
        firstFlights[to] = firstFlights[from];
        secondFlights[to] = secondFlights[from];
        thirdFlights[to] = thirdFlights[from];
    }
}
