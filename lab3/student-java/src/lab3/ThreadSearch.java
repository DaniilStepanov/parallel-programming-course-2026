package lab3;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

public class ThreadSearch {
    private final SeqSearch search;
    private final ExecutorService pool;
    private final int taskCount;

    public ThreadSearch(
            SeqSearch search,
            ExecutorService pool,
            int taskCount
    ) {
        if (taskCount < 1) {
            throw new IllegalArgumentException("taskCount must be positive");
        }

        this.search = search;
        this.pool = pool;
        this.taskCount = taskCount;
    }

    public SeqSearch.Result search(int from, int to, int day) throws InterruptedException {
        SeqSearch.Range range = search.firstFlights(from, day);
        int parts = Math.min(taskCount, range.size());

        List<Callable<SeqSearch.Result>> tasks = new ArrayList<>();

        for (int i = 0; i < parts; i++) {
            int begin = range.begin()
                    + (int) ((long) range.size() * i / parts);

            int end = range.begin()
                    + (int) ((long) range.size() * (i + 1) / parts);

            tasks.add(() -> search.searchRange(from, to, begin, end));
        }

        List<Future<SeqSearch.Result>> futures = pool.invokeAll(tasks);
        List<SeqSearch.Result> results = new ArrayList<>();

        for (Future<SeqSearch.Result> future : futures) {
            try {
                results.add(future.get());
            } catch (ExecutionException e) {
                throw new IllegalStateException(
                        "Route search failed", e.getCause());
            }
        }

        return SeqSearch.Result.merge(results);

    }

}
