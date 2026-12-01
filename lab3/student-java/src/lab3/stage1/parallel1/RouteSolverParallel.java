package lab3.stage1.parallel1;

import lab3.stage1.Query;
import lab3.stage1.ScheduleIndex;
import lab3.stage1.SearchResult;
import lab3.stage1.TopList;

import java.util.ArrayList;
import java.util.List;

/**
 * Параллельная версия №1 (этап 1): ручное деление первых рейсов между потоками.
 *
 * <p>Диапазон первых рейсов {@code [lo, hi)} режется на {@code threads} кусков; каждый кусок
 * обрабатывается своим {@link RouteChunk} (со своим {@code visited} и своим top-10) в отдельном потоке.
 * После ожидания всех потоков результаты сливаются: {@code count} складывается, top-10 объединяется.
 */
public class RouteSolverParallel {
    private final ScheduleIndex index;
    private final int fromId;
    private final int toId;
    private final int firstDayStart;
    private final int firstDayEnd;
    private final int threads;

    /** Куски последнего вызова {@link #solve()} — для отчёта «работа по потокам». */
    private final List<RouteChunk> chunks = new ArrayList<>();

    public RouteSolverParallel(ScheduleIndex index, Query query, int threads) {
        this.index = index;
        this.fromId = index.schedule().airportId(query.from());
        this.toId = index.schedule().airportId(query.to());
        this.firstDayStart = query.day() * 1440;
        this.firstDayEnd = firstDayStart + 1439;   // последняя минута дня D
        this.threads = threads;
    }

    public SearchResult solve() {
        int lo = index.windowStart(fromId, firstDayStart);
        int hi = index.windowEnd(fromId, firstDayEnd);
        int len = hi - lo;

        int base = len / threads;
        int rem = len % threads;

        chunks.clear();
        List<Thread> threadList = new ArrayList<>(threads);



        for (int t = 0; t < threads; t++) {
            int a = lo + t * base + Math.min(t, rem);
            int b = a + base + (t < rem ? 1 : 0);
            if (a >= b) break;                            // пустые/лишние куски не нужны
            RouteChunk chunk = new RouteChunk(index, fromId, toId, a, b);
            chunks.add(chunk);
            Thread thread = new Thread(chunk);
            threadList.add(thread);
            thread.start();
        }

        for (Thread thread : threadList) {
            try {
                thread.join();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("Прервано ожидание потока", ex);
            }
        }

        long totalCount = 0;
        TopList merged = new TopList(10);
        for (RouteChunk chunk : chunks) {
            totalCount += chunk.getCount();
            chunk.top().mergeInto(merged);
        }

        return new SearchResult(totalCount, merged.toLines());
    }

    /** Куски последнего {@link #solve()} (нужны для замера работы по потокам). */
    public List<RouteChunk> chunks() {
        return chunks;
    }
}
