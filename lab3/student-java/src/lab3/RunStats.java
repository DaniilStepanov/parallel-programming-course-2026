package lab3;

import java.util.Locale;
import java.util.concurrent.atomic.LongAdder;

final class RunStats {
    private final boolean enabled;
    private final LongAdder searches = new LongAdder();
    private final LongAdder requested = new LongAdder();
    private final LongAdder cancelled = new LongAdder();
    private final LongAdder tasks = new LongAdder();
    private final LongAdder wait = new LongAdder();
    private final LongAdder service = new LongAdder();
    private final LongAdder lag = new LongAdder();

    RunStats(Kit kit) {
        enabled = kit.intOption("stats", 0) != 0;
    }

    void search(Search search) {
        if (!enabled) return;
        searches.increment();
        lag.add(Math.max(0, 300_000_000L - search.remainingNanos()));
    }

    void enqueue() {
        if (enabled) requested.increment();
    }

    void timeout() {
        if (enabled) cancelled.increment();
    }

    void task(long queued, long started) {
        if (!enabled) return;
        tasks.increment();
        wait.add(started - queued);
        service.add(System.nanoTime() - started);
    }

    void report() {
        if (!enabled) return;
        double n = Math.max(1, searches.sum());
        double k = Math.max(1, tasks.sum());
        System.out.printf(Locale.ROOT,
                "stats searches=%d tasks=%d notStarted=%d cancelled=%d startLagMs=%.3f queueMs=%.3f serviceMs=%.3f slotSecondsPerSearch=%.4f%n",
                searches.sum(), tasks.sum(), requested.sum() - tasks.sum(), cancelled.sum(), lag.sum() / n / 1e6, wait.sum() / k / 1e6,
                service.sum() / k / 1e6, service.sum() / n / 1e9);
    }
}
