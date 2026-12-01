package lab3.search;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class SingleSearchStrategy implements SearchStrategy {
    private static final int MAX_FLIGHTS = 3;
    private final Schedule schedule;
    private final HashMap<Integer, HashMap<Integer, int[]>> departures;

    public SingleSearchStrategy(Schedule schedule, HashMap<Integer, HashMap<Integer, int[]>> departures) {
        this.schedule = schedule;
        this.departures = departures;
    }

    @Override
    public SearchResult search(Query query) {
        if (query.from() == query.to()) {
            return new SearchResult();
        }
        Set<Integer> excluded = new HashSet<>();
        excluded.add(query.from());
        excluded.add(query.to());
        return dfs(query, new ArrayList<>(), excluded, 0, Integer.MAX_VALUE);
    }

    private SearchResult dfs(
            Query query,
            List<Integer> path,
            Set<Integer> excluded,
            int price,
            int maxPrice
    ) {
        boolean firstFlight = path.isEmpty();
        int airport = firstFlight ? query.from() : schedule.to(path.getLast());
        int earliest = firstFlight ? query.day() * 1440 : schedule.arr(path.getLast()) + 60;
        int latest = earliest + (firstFlight ? 1439 : 300);
        HashMap<Integer, int[]> destinations = departures.get(airport);
        if (destinations == null) {
            return new SearchResult();
        }

        int[] finalFlights = destinations.get(query.to());
        SearchResult result = finalFlights == null
                ? new SearchResult()
                : searchDirectRoutes(finalFlights, earliest, latest, path, price, maxPrice);
        if (path.size() == MAX_FLIGHTS - 1) {
            return result;
        }

        for (var entry : destinations.entrySet()) {
            int destination = entry.getKey();
            if (excluded.contains(destination)) {
                continue;
            }
            int[] flights = entry.getValue();
            excluded.add(destination);
            for (int i = lowerBound(flights, earliest); i < flights.length; i++) {
                int id = flights[i];
                if (schedule.dep(id) > latest) {
                    break;
                }
                path.add(id);
                int totalPrice = price + schedule.price(id);
                int priceLimit = Math.min(maxPrice, result.priceLimit());
                result.merge(dfs(query, path, excluded, totalPrice, priceLimit));
                path.removeLast();
            }
            excluded.remove(destination);
        }
        return result;
    }

    private SearchResult searchDirectRoutes(
            int[] flights,
            int earliest,
            int latest,
            List<Integer> path,
            int price,
            int maxPrice
    ) {
        SearchResult result = new SearchResult();
        int start = lowerBound(flights, earliest);
        int end = lowerBound(flights, latest + 1);
        result.waysCount = end - start;
        if (price > maxPrice) {
            return result;
        }
        for (int i = start; i < end; i++) {
            int id = flights[i];
            int totalPrice = price + schedule.price(id);
            if (totalPrice > maxPrice) {
                continue;
            }
            path.add(id);
            int duration = schedule.arr(id) - schedule.dep(path.getFirst());
            result.addToTop(totalPrice, duration, path);
            path.removeLast();
        }
        return result;
    }

    private int lowerBound(int[] flights, int time) {
        int left = 0;
        int right = flights.length;
        while (left < right) {
            int middle = left + (right - left) / 2;
            if (schedule.dep(flights[middle]) < time) {
                left = middle + 1;
            } else {
                right = middle;
            }
        }
        return left;
    }
}
