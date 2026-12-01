package lab3.stage1.parallel3;

import lab3.stage1.Query;
import lab3.stage1.ScheduleIndex;
import lab3.stage1.SearchResult;
import lab3.stage1.TopList;
import lab3.stage1.parallel2.PartialResult;

import java.util.Map;
import java.util.concurrent.ForkJoinPool;

/**
 * Параллельная версия №3 (этап 1): параллельны ВСЕ плечи.
 *
 * <p>Фаза 1 ({@link BuildTask}, Fork/Join) параллельно обходит первые рейсы и их вторые плечи:
 * считает 1- и 2-рейсовые маршруты и собирает пары {@code (f0, f1)}. Фаза 2 ({@link PairTask},
 * Fork/Join) параллельно обрабатывает третье плечо по всем парам. Распараллелены все три плеча.
 *
 * <p>Дополнительно считает выполненную работу по потокам ({@link WorkTracker}) — для отчёта.
 */
public class RouteSolverFine {
    /** Порог для фазы сборки: сколько первых рейсов на задачу (сборка дёшева — берём мелко). */
    private static final int BUILD_THRESHOLD = 1;

    private final ScheduleIndex index;
    private final int fromId;
    private final int toId;
    private final int firstDayStart;
    private final int firstDayEnd;
    private final int threads;
    private final int threshold;

    private final WorkTracker tracker = new WorkTracker();

    // Замеры фаз последнего solve() — для диагностики (шаг 0 плана).
    private long buildNanos;
    private long pairNanos;
    private int pairCount;

    public RouteSolverFine(ScheduleIndex index, Query query, int threads, int threshold) {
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
            // Фаза 1: параллельно — 1-е и 2-е плечи + сбор пар (f0, f1).
            long t0 = System.nanoTime();
            BuildResult build = pool.invoke(new BuildTask(index, fromId, toId, lo, hi, BUILD_THRESHOLD, tracker));
            long t1 = System.nanoTime();

            // Фаза 2: параллельно — 3-е плечо по всем парам.
            long[] pairs = build.pairs();
            PartialResult routes = pool.invoke(new PairTask(index, toId, pairs, 0, pairs.length, threshold, tracker));
            long t2 = System.nanoTime();

            buildNanos = t1 - t0;
            pairNanos = t2 - t1;
            pairCount = pairs.length;

            long count = build.count() + routes.count();
            TopList top = build.top();
            routes.top().mergeInto(top);
            return new SearchResult(count, top.toLines());
        }
    }

    /** Работа по потокам последнего {@link #solve()} (поток -> суммарная работа). */
    public Map<Long, Long> workByThread() {
        return tracker.snapshot();
    }

    /** Длительность фазы сборки последнего {@link #solve()} (мс). */
    public double buildMs() {
        return buildNanos / 1_000_000.0;
    }

    /** Длительность фазы пар последнего {@link #solve()} (мс). */
    public double pairMs() {
        return pairNanos / 1_000_000.0;
    }

    /** Число собранных пар (f0, f1) в последнем {@link #solve()}. */
    public int pairCount() {
        return pairCount;
    }
}
