package lab3.stage1.solver;

import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.atomic.AtomicInteger;

final class Workers {

    private Workers() {
    }

    static int laneIndex(long[] work) {
        Thread t = Thread.currentThread();
        if (t instanceof ForkJoinWorkerThread worker) {
            int idx = worker.getPoolIndex();
            if (idx >= 0 && idx < work.length) {
                return idx;
            }
        }
        return work.length - 1;
    }

    static void account(long routes, long[] work) {
        if (routes != 0L) {
            work[laneIndex(work)] += routes;
        }
    }

    static void share(LocalTopK topK, AtomicInteger shared) {
        int worst = topK.worstPrice();
        int current = shared.get();
        while (worst < current && !shared.compareAndSet(current, worst)) {
            current = shared.get();
        }
    }
}
