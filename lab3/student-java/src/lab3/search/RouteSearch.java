package lab3.search;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class RouteSearch {
    private static final int MAX_FLIGHTS = 3;
    private final Schedule schedule;
    private final HashMap<Integer, HashMap<Integer, int[]>> departures;

    public RouteSearch(Schedule schedule, HashMap<Integer, HashMap<Integer, int[]>> departures) {
        this.schedule = schedule;
        this.departures = departures;
    }

    public SearchResult search(Query query, List<Integer> path) {
        return search(query, path, Integer.MAX_VALUE);
    }

    SearchResult search(Query query, List<Integer> path, int maxPrice) {
        Set<Integer> excluded = visitedAirports(query, path);
        excluded.add(query.to());
        int price = price(path);
        if (isComplete(query, path)) {
            SearchResult result = new SearchResult();
            result.waysCount = 1;
            if (price <= maxPrice) {
                int duration = schedule.arr(path.getLast()) - schedule.dep(path.getFirst());
                result.addToTop(price, duration, path);
            }
            return result;
        }
        return dfs(query, path, excluded, price, maxPrice);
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

    List<Integer> nextFlights(Query query, List<Integer> path) {
        boolean first = path.isEmpty();
        int airport = first ? query.from() : schedule.to(path.getLast());
        int earliest = first ? query.day() * 1440 : schedule.arr(path.getLast()) + 60;
        int latest = earliest + (first ? 1440 : 301);
        var destinations = departures.get(airport);
        Set<Integer> visited = visitedAirports(query, path);
        List<Integer> flights = new ArrayList<>();
        for (var entry : destinations.entrySet()) {
            if (visited.contains(entry.getKey())) {
                continue;
            }
            int[] ids = entry.getValue();
            int end = lowerBound(ids, latest);
            int start = lowerBound(ids, earliest);
            for (int i = start; i < end; i++) {
                flights.add(ids[i]);
            }
        }
        return flights;
    }

    boolean isComplete(Query query, List<Integer> path) {
        return !path.isEmpty() && schedule.to(path.getLast()) == query.to();
    }

    boolean isLastStep(List<Integer> path) {
        return path.size() == MAX_FLIGHTS - 1;
    }

    private Set<Integer> visitedAirports(Query query, List<Integer> path) {
        Set<Integer> visited = new HashSet<>();
        visited.add(query.from());
        for (int id : path) {
            visited.add(schedule.to(id));
        }
        return visited;
    }

    private int price(List<Integer> path) {
        int price = 0;
        for (int id : path) {
            price += schedule.price(id);
        }
        return price;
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
