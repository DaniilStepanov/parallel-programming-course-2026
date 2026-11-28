package lab3.stage1.sequence;

import lab3.Schedule;
import lab3.stage1.RouteSearch;
import lab3.stage1.ScheduleIndex;
import lab3.stage1.SearchResult;

import java.util.List;

public class SeqSearch {

    private final Schedule schedule;
    private final ScheduleIndex scheduleIndex;
    private final RouteSearch routeSearch;

    public SeqSearch(Schedule schedule) {
        this.schedule = schedule;
        this.scheduleIndex = new ScheduleIndex(schedule);
        this.routeSearch = new RouteSearch(schedule, scheduleIndex);
    }

    public SearchResult search(String from, String to, int day) {
        int fromId = schedule.airportId(from);
        int toId = schedule.airportId(to);
        if (fromId < 0 || toId < 0 || fromId == toId) {
            return new SearchResult(0, List.of());
        }

        int dayStart = day * 1440;
        List<Integer> firstFlights = scheduleIndex.departuresBetween(fromId, dayStart, dayStart + 1440);

        return routeSearch.searchRange(firstFlights, 0, firstFlights.size(), fromId, toId);
    }
}
