package lab3.price.service.search;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class ThreadPoolSearchEngineService extends ConsistentSearchEngine {
    private final ExecutorService pool;
    private final int chunkSize;

    public ThreadPoolSearchEngineService(Schedule schedule, FlightIndex index, int threads, int chunkSize) {
        super(schedule, index);
        if (threads < 1 || chunkSize < 1) {
            throw new IllegalArgumentException("threads and chunk size must be positive");
        }
        this.pool = Executors.newFixedThreadPool(threads);
        this.chunkSize = chunkSize;
    }

    @Override
    public SearchResult findRelevantedTrips(String fromAirport, String toAirport, int dayStart) {
        SearchRequest request = request(fromAirport, toAirport, dayStart);
        List<Future<SearchAccumulator>> futures = new ArrayList<>();
        for (int begin = request.begin(); begin < request.end();) {
            int start = begin;
            int end = (int) Math.min(request.end(), (long) begin + chunkSize);
            futures.add(pool.submit(() -> searchRange(request, start, end)));
            begin = end;
        }

        SearchAccumulator result = new SearchAccumulator();
        try {
            for (Future<SearchAccumulator> future : futures) {
                result.merge(future.get());
            }
        } catch (InterruptedException e) {
            futures.forEach(future -> future.cancel(true));
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Search interrupted", e);
        } catch (ExecutionException e) {
            futures.forEach(future -> future.cancel(true));
            throw new IllegalStateException("Search failed", e.getCause());
        }
        return result.finish(schedule);
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }
}
