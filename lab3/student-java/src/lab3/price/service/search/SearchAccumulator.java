package lab3.price.service.search;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lab3.Schedule;
import lab3.price.service.Flight;
import lab3.price.service.Trip;

public final class SearchAccumulator {
    private static final int LIMIT = 10;

    private final long[] prices = new long[LIMIT];
    private final long[] durations = new long[LIMIT];
    private final int[] firstFlights = new int[LIMIT];
    private final int[] secondFlights = new int[LIMIT];
    private final int[] thirdFlights = new int[LIMIT];
    private int size;
    private long count;

    long count() { return count; }

    public void addCount(long value) {
        count = Math.addExact(count, value);
    }

    public void offer(long price, long duration, int first, int second, int third) {
        if (first < 0 || second < -1 || third < -1 || (second == -1 && third != -1)) {
            throw new IllegalArgumentException("invalid flight IDs");
        }

        int position = 0;
        while (position < size && compare(position, price, duration, first, second, third) <= 0) {
            position++;
        }
        if (position == LIMIT) {
            return;
        }

        int last = Math.min(size, LIMIT - 1);
        for (int i = last; i > position; i--) {
            prices[i] = prices[i - 1];
            durations[i] = durations[i - 1];
            firstFlights[i] = firstFlights[i - 1];
            secondFlights[i] = secondFlights[i - 1];
            thirdFlights[i] = thirdFlights[i - 1];
        }
        prices[position] = price;
        durations[position] = duration;
        firstFlights[position] = first;
        secondFlights[position] = second;
        thirdFlights[position] = third;
        if (size < LIMIT) {
            size++;
        }
    }

    public void merge(SearchAccumulator other) {
        Objects.requireNonNull(other, "other");
        long mergedCount = Math.addExact(count, other.count);
        if (other == this) {
            SearchAccumulator snapshot = new SearchAccumulator();
            for (int i = 0; i < size; i++) {
                snapshot.offer(prices[i], durations[i], firstFlights[i], secondFlights[i], thirdFlights[i]);
            }
            other = snapshot;
        }
        for (int i = 0; i < other.size; i++) {
            offer(other.prices[i], other.durations[i], other.firstFlights[i],
                    other.secondFlights[i], other.thirdFlights[i]);
        }
        count = mergedCount;
    }

    public SearchResult finish(Schedule schedule) {
        Objects.requireNonNull(schedule, "schedule");
        List<Trip> trips = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            Trip trip = new Trip();
            addFlight(trip, schedule, firstFlights[i]);
            if (secondFlights[i] != -1) {
                addFlight(trip, schedule, secondFlights[i]);
            }
            if (thirdFlights[i] != -1) {
                addFlight(trip, schedule, thirdFlights[i]);
            }
            trips.add(trip);
        }
        return new SearchResult(count, List.copyOf(trips));
    }

    private int compare(int index, long price, long duration, int first, int second, int third) {
        int result = Long.compare(prices[index], price);
        if (result == 0) result = Long.compare(durations[index], duration);
        if (result == 0) result = Integer.compare(firstFlights[index], first);
        if (result == 0) result = Integer.compare(secondFlights[index], second);
        if (result == 0) result = Integer.compare(thirdFlights[index], third);
        return result;
    }

    private static void addFlight(Trip trip, Schedule schedule, int id) {
        if (id >= schedule.nFlights) {
            throw new IndexOutOfBoundsException("flight ID: " + id);
        }
        trip.addFlight(new Flight(id, schedule.from(id), schedule.to(id),
                schedule.price(id), schedule.dep(id), schedule.arr(id)));
    }
}
