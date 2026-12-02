package lab3.search;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.atomic.AtomicInteger;

public class ForkJoinStrategy implements SearchStrategy {
    private final RouteSearch routeSearch;
    private final ForkJoinPool pool;
    private final int threshold;

    public ForkJoinStrategy(
            Schedule schedule,
            HashMap<Integer, HashMap<Integer, int[]>> departures,
            int threads,
            int threshold
    ) {
        this.routeSearch = new RouteSearch(schedule, departures);
        this.pool = new ForkJoinPool(threads);
        this.threshold = threshold;
    }

    @Override
    public SearchResult search(Query query) {
        var maxPrice = new AtomicInteger(Integer.MAX_VALUE);
        return pool.invoke(ForkJoinTask.adapt(() -> searchPath(query, new ArrayList<>(), maxPrice)));
    }

    private SearchResult searchPath(Query query, List<Integer> path, AtomicInteger maxPrice) {
        if (routeSearch.isComplete(query, path) || routeSearch.isLastStep(path)) {
            return routeSearch.search(query, path, maxPrice.get());
        }
        return searchFlights(query, path, routeSearch.nextFlights(query, path), maxPrice);
    }

    private SearchResult searchFlights(
            Query query,
            List<Integer> path,
            List<Integer> flights,
            AtomicInteger maxPrice
    ) {
        if (flights.size() <= threshold) {
            SearchResult result = new SearchResult();
            for (int id : flights) {
                path.add(id);
                result.merge(searchPath(query, path, maxPrice));
                maxPrice.accumulateAndGet(result.priceLimit(), Math::min);
                path.removeLast();
            }
            return result;
        }
        int middle = flights.size() / 2;
        var leftPath = new ArrayList<>(path);
        var left = ForkJoinTask.adapt(() -> searchFlights(query, leftPath, flights.subList(0, middle), maxPrice));
        left.fork();
        SearchResult result = searchFlights(query, path, flights.subList(middle, flights.size()), maxPrice);
        result.merge(left.join());
        maxPrice.accumulateAndGet(result.priceLimit(), Math::min);
        return result;
    }

    @Override
    public void close() {
        pool.close();
    }
}
