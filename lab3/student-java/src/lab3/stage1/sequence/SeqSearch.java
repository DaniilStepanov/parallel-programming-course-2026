package lab3.stage1.sequence;

import lab3.Schedule;
import lab3.stage1.RouteSearch;
import lab3.stage1.Search;
import lab3.stage1.SearchResult;

import java.util.List;

public class SeqSearch implements Search {

    private final RouteSearch routeSearch;

    public SeqSearch(Schedule schedule) {
        this.routeSearch = new RouteSearch(schedule);
    }

    @Override
    public SearchResult search(String from, String to, int day) {
        var prepared = routeSearch.prepareQuery(from, to, day);
        if (prepared.isEmpty()) {
            return new SearchResult(0, List.of());
        }

        var query = prepared.get();
        List<Integer> firstFlights = query.firstFlights();
        return routeSearch.searchRange(firstFlights, 0, firstFlights.size(), query.fromId(), query.toId());
    }
}
