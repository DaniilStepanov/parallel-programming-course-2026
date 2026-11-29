package lab3.stage1.parallel.forkJoin;

import lab3.Schedule;
import lab3.stage1.RouteSearch;
import lab3.stage1.Search;
import lab3.stage1.SearchResult;

import java.util.List;
import java.util.concurrent.ForkJoinPool;

public class ForkJoinRouteSearch implements AutoCloseable, Search {

    private final RouteSearch routeSearch;
    private final ForkJoinPool pool;
    private final int threshold;

    public ForkJoinRouteSearch(Schedule schedule, int parallelism, int threshold) {
        if (parallelism <= 0 || threshold <= 0) {
            throw new IllegalArgumentException("Число потоков и порог деления должны быть положительными");
        }
        this.routeSearch = new RouteSearch(schedule);
        this.pool = new ForkJoinPool(parallelism);
        this.threshold = threshold;
    }

    @Override
    public SearchResult search(String from, String to, int day) {
        var prepared = routeSearch.prepareQuery(from, to, day);
        if (prepared.isEmpty()) {
            return new SearchResult(0, List.of());
        }

        var query = prepared.get();
        List<Integer> firstFlights = query.firstFlights();
        return pool.invoke(new SearchTask(routeSearch, firstFlights, 0, firstFlights.size(), query.fromId(), query.toId(), threshold));
    }

    @Override
    public void close() {
        pool.close();
    }
}
