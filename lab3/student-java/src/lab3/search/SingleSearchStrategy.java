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
    private final HashMap<Integer, List<Integer>> departures;

    public SingleSearchStrategy(Schedule schedule, HashMap<Integer, List<Integer>> departures) {
        this.schedule = schedule;
        this.departures = departures;
    }

    @Override
    public SearchResult search(Query query) {
        Set<Integer> visited = new HashSet<>();
        visited.add(query.from());
        return dfs(query, new ArrayList<>(), visited, 0);
    }

    private SearchResult dfs(
            Query query,
            List<Integer> path,
            Set<Integer> visited,
            int price
    ) {
        SearchResult result = new SearchResult();
        boolean firstFlight = path.isEmpty();
        int airport = firstFlight ? query.from() : schedule.to(path.getLast());
        int earliest = firstFlight ? query.day() * 1440 : schedule.arr(path.getLast()) + 60;
        int latest = earliest + (firstFlight ? 1439 : 300);

        List<Integer> flights = departures.getOrDefault(airport, List.of());
        for (int i = firstDeparture(flights, earliest); i < flights.size(); i++) {
            int id = flights.get(i);
            int departure = schedule.dep(id);
            if (departure > latest) {
                break;
            }
            int destination = schedule.to(id);
            if (visited.contains(destination)) {
                continue;
            }

            path.add(id);
            int totalPrice = price + schedule.price(id);
            if (destination == query.to()) {
                int duration = schedule.arr(id) - schedule.dep(path.getFirst());
                result.add(totalPrice, duration, path);
            } else if (path.size() < MAX_FLIGHTS) {
                visited.add(destination);
                result.merge(dfs(query, path, visited, totalPrice));
                visited.remove(destination);
            }
            path.removeLast();
        }
        return result;
    }

    private int firstDeparture(List<Integer> flights, int time) {
        int left = 0;
        int right = flights.size();
        while (left < right) {
            int middle = left + (right - left) / 2;
            if (schedule.dep(flights.get(middle)) < time) {
                left = middle + 1;
            } else {
                right = middle;
            }
        }
        return left;
    }
}
