package lab3.price.service.search;

import lab3.Schedule;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;
import java.util.stream.IntStream;

public class ParallelStreamSearchEngineService extends ConsistentSearchEngine {
    private final ForkJoinPool pool;
    private final int chunkSize;

    public ParallelStreamSearchEngineService(Schedule schedule, FlightIndex index, int threads, int chunkSize) {
        super(schedule, index);
        if (threads < 1 || chunkSize < 1) {
            throw new IllegalArgumentException("threads and chunk size must be positive");
        }
        this.pool = new ForkJoinPool(threads);
        this.chunkSize = chunkSize;
    }

    @Override
    public SearchResult findRelevantedTrips(String fromAirport, String toAirport, int dayStart) {
        SearchRequest request = request(fromAirport, toAirport, dayStart);
        int chunks = Math.ceilDiv(request.end() - request.begin(), chunkSize);
        var future = pool.submit(() -> IntStream.range(0, chunks).parallel()
                                                .mapToObj(chunk -> {
                                                    int begin = request.begin() + chunk * chunkSize;
                                                    int end = (int) Math.min(request.end(), (long) begin + chunkSize);
                                                    return searchRange(request, begin, end);
                                                })
                                                .collect(SearchAccumulator::new, SearchAccumulator::merge, SearchAccumulator::merge));
        try {
            return future.get().finish(schedule);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Search interrupted", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Search failed", e.getCause());
        }
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }
}
