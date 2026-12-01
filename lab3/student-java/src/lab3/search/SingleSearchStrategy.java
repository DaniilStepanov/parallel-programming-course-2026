package lab3.search;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.HashMap;

public class SingleSearchStrategy implements SearchStrategy {
    private final RouteSearch routeSearch;

    public SingleSearchStrategy(Schedule schedule, HashMap<Integer, HashMap<Integer, int[]>> departures) {
        this.routeSearch = new RouteSearch(schedule, departures);
    }

    @Override
    public SearchResult search(Query query) {
        return routeSearch.search(query, new ArrayList<>());
    }
}
