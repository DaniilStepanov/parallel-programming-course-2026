package lab3.stage1;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.PriorityQueue;

public class RouteSearch {

    private static final int MINUTES_PER_DAY = 1440;
    private static final int TOP_LIMIT = 10;
    private static final Comparator<Route> ROUTE_ORDER = Comparator.comparingInt(Route::price)
            .thenComparingInt(Route::duration)
            .thenComparing(Route::flightIds, RouteSearch::compareFlightIds);

    private final Schedule schedule;
    private final ScheduleIndex scheduleIndex;

    public RouteSearch(Schedule schedule) {
        this(schedule, new ScheduleIndex(schedule));
    }

    public RouteSearch(Schedule schedule, ScheduleIndex scheduleIndex) {
        this.schedule = schedule;
        this.scheduleIndex = scheduleIndex;
    }

    public record PreparedQuery(int fromId, int toId, List<Integer> firstFlights) {
    }

    public Optional<PreparedQuery> prepareQuery(String from, String to, int day) {
        int fromId = schedule.airportId(from);
        int toId = schedule.airportId(to);
        if (fromId < 0 || toId < 0 || fromId == toId) {
            return Optional.empty();
        }

        int dayStart = day * MINUTES_PER_DAY;
        List<Integer> firstFlights = scheduleIndex.departuresBetween(fromId, dayStart, dayStart + MINUTES_PER_DAY);
        return Optional.of(new PreparedQuery(fromId, toId, firstFlights));
    }

    public SearchResult searchRange(List<Integer> firstFlights, int start, int end, int fromId, int toId) {

        var top = new PriorityQueue<>(TOP_LIMIT, ROUTE_ORDER.reversed());
        long count = 0;

        for (int i = start; i < end; i++) {
            int first = firstFlights.get(i);
            int via = schedule.to(first);

            if (via == toId) {
                count++;
                offerRoute(top, first, first, schedule.price(first));
                continue;
            }
            if (via == fromId) {
                continue;
            }

            int arrival = schedule.arr(first);
            for (int second : scheduleIndex.departuresBetween(via, arrival + 60, arrival + 361)) {
                int secondVia = schedule.to(second);
                int twoLegPrice = schedule.price(first) + schedule.price(second);

                if (secondVia == toId) {
                    count++;
                    offerRoute(top, first, second, twoLegPrice);
                    continue;
                }

                if (secondVia == fromId || secondVia == via) {
                    continue;
                }

                int secondArrival = schedule.arr(second);
                for (int third : scheduleIndex.departuresBetween(secondVia, toId, secondArrival + 60, secondArrival + 361)) {
                    count++;
                    offerRoute(top, first, second, third, twoLegPrice + schedule.price(third));
                }
            }
        }
        List<Route> orderedTop = new ArrayList<>(top);
        orderedTop.sort(ROUTE_ORDER);
        return new SearchResult(count, List.copyOf(orderedTop));
    }

    public void offerRoute(PriorityQueue<Route> top, int first, int last, int price) {
        Route worst = top.size() == TOP_LIMIT ? top.peek() : null;
        if (worst != null && price > worst.price()) {
            return;
        }

        List<Integer> flightIds = first == last ? List.of(first) : List.of(first, last);
        var route = new Route(flightIds, price, schedule.arr(last) - schedule.dep(first));
        if (worst != null) {
            if (ROUTE_ORDER.compare(route, worst) >= 0) {
                return;
            }
            top.remove();
        }
        top.add(route);
    }

    private void offerRoute(PriorityQueue<Route> top, int first, int second, int third, int price) {
        Route worst = top.size() == TOP_LIMIT ? top.peek() : null;
        if (worst != null && price > worst.price()) {
            return;
        }

        List<Integer> flightIds = List.of(first, second, third);
        var route = new Route(flightIds, price, schedule.arr(third) - schedule.dep(first));
        if (worst != null) {
            if (ROUTE_ORDER.compare(route, worst) >= 0) {
                return;
            }
            top.remove();
        }
        top.add(route);
    }

    public static int compareFlightIds(List<Integer> left, List<Integer> right) {
        for (int i = 0; i < Math.min(left.size(), right.size()); i++) {
            int order = Integer.compare(left.get(i), right.get(i));
            if (order != 0) {
                return order;
            }
        }
        return Integer.compare(left.size(), right.size());
    }

    public SearchResult merge(List<SearchResult> partials) {
        long count = 0;
        List<Route> candidates = new ArrayList<>();
        for (SearchResult partial : partials) {
            count += partial.count();
            candidates.addAll(partial.topRoutes());
        }

        candidates.sort(ROUTE_ORDER);
        int topSize = Math.min(TOP_LIMIT, candidates.size());
        return new SearchResult(count, List.copyOf(candidates.subList(0, topSize)));
    }
}
