package lab3.stage1;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ScheduleIndex {

    private final Map<Integer, List<Integer>> departures = new HashMap<>();
    private final Map<Integer, Map<Integer, List<Integer>>> departuresByRoute = new HashMap<>();
    private final Schedule schedule;

    public ScheduleIndex(Schedule schedule) {
        this.schedule = schedule;
        for (int flightId = 0; flightId < schedule.nFlights; flightId++) {
            int airportId = schedule.from(flightId);
            departures.computeIfAbsent(airportId, id -> new ArrayList<>())
                    .add(flightId);
        }

        for (var entry : departures.entrySet()) {
            List<Integer> flights = entry.getValue();
            flights.sort(Comparator.comparingInt(schedule::dep));

            // Grouping the sorted list preserves departure order within each route.
            Map<Integer, List<Integer>> byDestination = new HashMap<>();
            for (Integer flightId : flights) {
                int toId = schedule.to(flightId);
                byDestination.computeIfAbsent(toId, id -> new ArrayList<>()).add(flightId);
            }

            // Lookups can return sublists of these immutable lists without copying flight IDs.
            entry.setValue(List.copyOf(flights));
            byDestination.replaceAll((toId, routeFlights) -> List.copyOf(routeFlights));
            departuresByRoute.put(entry.getKey(), byDestination);
        }
    }

    public List<Integer> departuresBetween(int airportId, int fromInclusive, int toExclusive) {
        return inDepartureWindow(departures.get(airportId), fromInclusive, toExclusive);
    }

    public List<Integer> departuresBetween(int fromId, int toId, int fromInclusive, int toExclusive) {
        var byDestination = departuresByRoute.get(fromId);
        if (byDestination == null) {
            return List.of();
        }
        return inDepartureWindow(byDestination.get(toId), fromInclusive, toExclusive);
    }

    private List<Integer> inDepartureWindow(List<Integer> flights, int fromInclusive, int toExclusive) {
        if (flights == null || fromInclusive >= toExclusive) {
            return List.of();
        }

        int left = lowerBound(flights, fromInclusive);
        int right = lowerBound(flights, toExclusive);
        return flights.subList(left, right);
    }

    private int lowerBound(List<Integer> flights, int minute) {
        int lo = 0;
        int hi = flights.size();

        while (lo < hi) {
            int mid = lo + (hi - lo) / 2;
            int flightId = flights.get(mid);

            if (schedule.dep(flightId) < minute) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }
}
