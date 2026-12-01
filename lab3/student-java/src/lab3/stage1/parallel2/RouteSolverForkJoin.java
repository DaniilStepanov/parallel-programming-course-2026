package lab3.stage1.parallel2;

import lab3.stage1.Query;
import lab3.stage1.ScheduleIndex;
import lab3.stage1.SearchResult;

import java.util.concurrent.ForkJoinPool;

/**
 * Параллельная версия №2 (этап 1): Fork/Join с порогом деления.
 *
 * <p>Диапазон первых рейсов {@code [lo, hi)} рекурсивно делится задачами {@link RangeTask} пополам,
 * пока размер не станет {@code <= threshold}; тогда поддиапазон обрабатывает один {@code RouteChunk}
 * (со своим {@code visited} и своим top-10). Нагрузку выравнивает сам пул (work-stealing).
 */
public class RouteSolverForkJoin {
    private final ScheduleIndex index;
    private final int fromId;
    private final int toId;
    private final int firstDayStart;
    private final int firstDayEnd;
    private final int threads;
    private final int threshold;

    public RouteSolverForkJoin(ScheduleIndex index, Query query, int threads, int threshold) {
        this.index = index;
        this.fromId = index.schedule().airportId(query.from());
        this.toId = index.schedule().airportId(query.to());
        this.firstDayStart = query.day() * 1440;
        this.firstDayEnd = firstDayStart + 1439;   // последняя минута дня D
        this.threads = threads;
        this.threshold = threshold;
    }

    public SearchResult solve() {
        int lo = index.windowStart(fromId, firstDayStart);
        int hi = index.windowEnd(fromId, firstDayEnd);

        try (ForkJoinPool pool = new ForkJoinPool(threads)) {
            PartialResult result = pool.invoke(new RangeTask(index, fromId, toId, lo, hi, threshold));
            return new SearchResult(result.count(), result.top().toLines());
        }
    }
}
