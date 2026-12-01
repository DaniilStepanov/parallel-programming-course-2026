package lab3.search;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PoolSearchStrategy implements SearchStrategy {
    private final Schedule schedule;
    private final RouteSearch routeSearch;
    private final HashMap<Integer, HashMap<Integer, int[]>> departures;
    private final ExecutorService pool;

    public PoolSearchStrategy(
            Schedule schedule,
            HashMap<Integer, HashMap<Integer, int[]>> departures,
            int threads
    ) {
        this.schedule = schedule;
        this.routeSearch = new RouteSearch(schedule, departures);
        this.departures = departures;
        this.pool = Executors.newFixedThreadPool(threads);
    }

    @Override
    public SearchResult search(Query query) {
        var destinations = departures.get(query.from());
        var tasks = new ArrayList<CompletableFuture<SearchResult>>();
        for (int[] flights : destinations.values()) {
            tasks.add(CompletableFuture.supplyAsync(() -> {
                SearchResult partial = new SearchResult();
                var path = new ArrayList<Integer>();
                int earliest = query.day() * 1440;
                int latest = earliest + 1440;
                for (int id : flights) {
                    int departure = schedule.dep(id);
                    if (departure < earliest) {
                        continue;
                    }
                    if (departure >= latest) {
                        break;
                    }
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
