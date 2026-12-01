package lab3.stage1.parallel3;

import lab3.stage1.ScheduleIndex;
import lab3.stage1.TopList;

import java.util.List;
import java.util.concurrent.RecursiveTask;

/**
 * Фаза сборки (параллельная): обходит первые рейсы (1-е плечо) и их вторые плечи, считает
 * 1- и 2-рейсовые маршруты и собирает пары {@code (f0, f1)} для обработки третьего плеча.
 */
public class BuildTask extends RecursiveTask<BuildResult> {
    private static final int MIN_LAYOVER = 60;
    private static final int MAX_LAYOVER = 360;

    private final ScheduleIndex index;
    private final int fromId;
    private final int toId;
    private final int lo;
    private final int hi;
    private final int threshold;   // сколько первых рейсов на задачу
    private final WorkTracker tracker;

    public BuildTask(ScheduleIndex index, int fromId, int toId, int lo, int hi, int threshold, WorkTracker tracker) {
        this.index = index;
        this.fromId = fromId;
        this.toId = toId;
        this.lo = lo;
        this.hi = hi;
        this.threshold = threshold;
        this.tracker = tracker;
    }

    @Override
    protected BuildResult compute() {
        if (hi - lo <= threshold) {
            return buildRange(lo, hi);
        }
        int mid = (lo + hi) >>> 1;
        BuildTask left = new BuildTask(index, fromId, toId, lo, mid, threshold, tracker);
        BuildTask right = new BuildTask(index, fromId, toId, mid, hi, threshold, tracker);
        left.fork();
        BuildResult r = right.compute();
        BuildResult l = left.join();
        return BuildResult.merge(l, r);
    }

    private BuildResult buildRange(int from, int to) {
        long count = 0;
        long work = 0;
        TopList top = new TopList(10);
        LongList pairs = new LongList();
        for (int pos = from; pos < to; pos++) {
            work++;
            int f0 = index.flightIdAt(pos);
            int a = index.toOf(f0);
            if (a == fromId) continue;
            if (a == toId) {                                  // маршрут из 1 рейса
                count++;
                top.add(index.priceOf(f0), index.arrOf(f0) - index.depOf(f0), f0, -1, -1);
                continue;
            }
            int arr0 = index.arrOf(f0);
            int dep0 = index.depOf(f0);
            for (int innerPos = index.windowStart(a, arr0 + MIN_LAYOVER); innerPos < index.windowEnd(a, arr0 + MAX_LAYOVER); innerPos++) {
                work++;
                int f1 = index.flightIdAt(innerPos);
                int b = index.toOf(f1);
                if (b == fromId || b == a) continue;
                if (b == toId) {                              // маршрут из 2 рейсов
                    count++;
                    top.add(index.priceOf(f0) + index.priceOf(f1), index.arrOf(f1) - dep0, f0, f1, -1);
                    continue;
                }
                pairs.add(((long) f0 << 32) | (f1 & 0xFFFFFFFFL));
            }
        }
        tracker.add(work);
        return new BuildResult(count, top, List.of(pairs.toArray()));
    }
}
