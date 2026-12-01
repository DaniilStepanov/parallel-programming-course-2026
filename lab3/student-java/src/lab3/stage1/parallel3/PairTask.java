package lab3.stage1.parallel3;

import lab3.stage1.ScheduleIndex;
import lab3.stage1.TopList;
import lab3.stage1.parallel2.PartialResult;

import java.util.concurrent.RecursiveTask;

/**
 * Задача над диапазоном {@code [lo, hi)} массива пар {@code (f0, f1)}.
 *
 * <p>Лист (размер <= порога) перебирает свои пары и обрабатывает третье плечо {@code b -> TO};
 * внутренние узлы делят диапазон пополам (fork/compute/join) и сливают результаты.
 */
public class PairTask extends RecursiveTask<PartialResult> {
    private static final int MIN_LAYOVER = 60;
    private static final int MAX_LAYOVER = 360;

    private final ScheduleIndex index;
    private final int toId;
    private final long[] pairs;      // пара упакована как (f0 << 32) | f1
    private final int lo;
    private final int hi;
    private final int threshold;     // порог: сколько ПАР на задачу
    private final WorkTracker tracker;

    public PairTask(ScheduleIndex index, int toId, long[] pairs, int lo, int hi, int threshold, WorkTracker tracker) {
        this.index = index;
        this.toId = toId;
        this.pairs = pairs;
        this.lo = lo;
        this.hi = hi;
        this.threshold = threshold;
        this.tracker = tracker;
    }

    @Override
    protected PartialResult compute() {
        if (hi - lo <= threshold) {
            return solveRange(lo, hi);
        }
        int mid = (lo + hi) >>> 1;
        PairTask left = new PairTask(index, toId, pairs, lo, mid, threshold, tracker);
        PairTask right = new PairTask(index, toId, pairs, mid, hi, threshold, tracker);
        left.fork();
        PartialResult r = right.compute();
        PartialResult l = left.join();
        return merge(l, r);
    }

    /** Обрабатывает третье плечо для пар в диапазоне [from, to). */
    private PartialResult solveRange(int from, int to) {
        long count = 0;
        long work = 0;
        TopList top = new TopList(10);
        for (int i = from; i < to; i++) {
            work++;
            long key = pairs[i];
            int f0 = (int) (key >>> 32);
            int f1 = (int) (key & 0xFFFFFFFFL);

            int b = index.toOf(f1);
            int arrivalB = index.arrOf(f1);
            int firstDep = index.depOf(f0);

            int s = index.pairWindowStart(b, toId, arrivalB + MIN_LAYOVER);
            int e = index.pairWindowEnd(b, toId, arrivalB + MAX_LAYOVER);
            count += e - s;

            int price01 = index.priceOf(f0) + index.priceOf(f1);
            for (int j = s; j < e; j++) {
                work++;
                int f2 = index.pairFlightIdAt(j);
                top.add(price01 + index.priceOf(f2), index.arrOf(f2) - firstDep, f0, f1, f2);
            }
        }
        tracker.add(work);
        return new PartialResult(count, top);
    }

    private PartialResult merge(PartialResult l, PartialResult r) {
        TopList t = l.top();
        r.top().mergeInto(t);
        return new PartialResult(l.count() + r.count(), t);
    }
}
