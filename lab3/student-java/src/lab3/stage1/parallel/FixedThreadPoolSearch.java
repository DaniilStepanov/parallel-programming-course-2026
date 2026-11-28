package lab3.stage1.parallel;

import lab3.Schedule;
import lab3.stage1.RouteSearch;
import lab3.stage1.ScheduleIndex;
import lab3.stage1.SearchResult;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class FixedThreadPoolSearch implements AutoCloseable {

    private final Schedule schedule;
    private final ScheduleIndex scheduleIndex;
    private final RouteSearch routeSearch;
    private final int chunkSize;
    private final ExecutorService workers;

    public FixedThreadPoolSearch(Schedule schedule, int poolSize, int chunkSize) {
        if (poolSize <= 0 || chunkSize <= 0) {
            throw new IllegalArgumentException("Размер пула и размер порции должны быть положительными");
        }
        this.schedule = schedule;
        this.scheduleIndex = new ScheduleIndex(schedule);
        this.routeSearch = new RouteSearch(schedule, scheduleIndex);
        this.chunkSize = chunkSize;
        this.workers = Executors.newFixedThreadPool(poolSize);
    }

    public SearchResult search(String from, String to, int day) {
        int fromId = schedule.airportId(from);
        int toId = schedule.airportId(to);
        if (fromId < 0 || toId < 0 || fromId == toId) {
            return new SearchResult(0, List.of());
        }
        int dayStart = day * 1440;
        List<Integer> firstFlights = scheduleIndex.departuresBetween(fromId, dayStart, dayStart + 1440);

        List<Callable<SearchResult>> tasks = new ArrayList<>();
        for (int start = 0; start < firstFlights.size();) {
            int fromIndex = start;
            int toIndex = start + Math.min(chunkSize, firstFlights.size() - start);

            tasks.add(() -> routeSearch.searchRange(firstFlights, fromIndex, toIndex, fromId, toId));
            start = toIndex;
        }

        try {
            List<Future<SearchResult>> futures = workers.invokeAll(tasks);
            List<SearchResult> partials = new ArrayList<>(futures.size());

            for (Future<SearchResult> future : futures) {
                partials.add(future.get());
            }

            return routeSearch.merge(partials);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Поиск прерван", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Ошибка в задаче поиска", e.getCause());
        }
    }

    @Override
    public void close() {
        workers.close();
    }
}
