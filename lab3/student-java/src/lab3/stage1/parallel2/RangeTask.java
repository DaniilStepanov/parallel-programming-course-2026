package lab3.stage1.parallel2;

import lab3.stage1.ScheduleIndex;
import lab3.stage1.TopList;
import lab3.stage1.parallel1.RouteChunk;

import java.util.concurrent.RecursiveTask;

public class RangeTask extends RecursiveTask<PartialResult> {

    private final ScheduleIndex index;
    private final int fromId;
    private final int toId;
    private final int posLo;        // диапазон позиций первых рейсов в byFrom
    private final int posHi;
    private final int threshold;

    public RangeTask(ScheduleIndex index, int fromId, int toId, int posLo, int posHi, int threshold) {
        this.index = index;
        this.fromId = fromId;
        this.toId = toId;
        this.posLo = posLo;
        this.posHi = posHi;
        this.threshold = threshold;
    }

    @Override
    protected PartialResult compute() {
        if((posHi - posLo) <= threshold) {
            RouteChunk chunk = new RouteChunk(index, fromId, toId, posLo, posHi);
            chunk.run();
            return new PartialResult(chunk.getCount(), chunk.top());
        }

        int mid = (posLo + posHi) >>> 1;
        RangeTask left = new RangeTask(index, fromId, toId, posLo, mid, threshold);
        RangeTask right = new RangeTask(index, fromId, toId, mid, posHi, threshold);
        left.fork();

        PartialResult r = right.compute();
        PartialResult l = left.join();
        return merge(l, r);
    }

    private PartialResult merge(PartialResult l, PartialResult r) {
        TopList t = l.top();
        r.top().mergeInto(t);
        return new PartialResult(l.count() + r.count(), t);
    }
}
