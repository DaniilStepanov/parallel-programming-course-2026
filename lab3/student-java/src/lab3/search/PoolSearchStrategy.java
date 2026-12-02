package lab3.search;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PoolSearchStrategy implements SearchStrategy {
    private final Schedule schedule;
    private final RouteSearch routeSearch;
    private final ExecutorService pool;

    public PoolSearchStrategy(
            Schedule schedule,
            HashMap<Integer, HashMap<Integer, int[]>> departures,
            int threads
    ) {
        this.schedule = schedule;
        this.routeSearch = new RouteSearch(schedule, departures);
        this.pool = Executors.newFixedThreadPool(threads);
    }

    @Override
    public SearchResult search(Query query) {
        var directions = new HashMap<Integer, List<Integer>>();
        for (int id : routeSearch.nextFlights(query, List.of())) {
            directions.computeIfAbsent(schedule.to(id), key -> new ArrayList<>()).add(id);
        }
        var tasks = new ArrayList<CompletableFuture<SearchResult>>();
        for (List<Integer> flights : directions.values()) {
            tasks.add(CompletableFuture.supplyAsync(() -> {
                SearchResult partial = new SearchResult();
                var path = new ArrayList<Integer>();
                for (int id : flights) {
                    path.add(id);
                    partial.merge(routeSearch.search(query, path));
                    path.removeLast();
                }
                return partial;
            }, pool));
        }
        SearchResult result = new SearchResult();
        for (var task : tasks) {
            result.merge(task.join());
        }
        return result;
    }

    @Override
    public void close() {
        pool.close();
    }
}
