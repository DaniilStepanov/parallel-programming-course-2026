package lab3;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class BlockingAggregator implements Aggregator {
    private final AirlineClient client;
    private final RunStats stats;
    private final ThreadPoolExecutor pool;
    private final ScheduledExecutorService deadlineTimer = Executors.newSingleThreadScheduledExecutor();
    private final Map<String, Semaphore> airlinePermits = new HashMap<>();
    private final long marginNanos;

    public BlockingAggregator(Kit kit) {
        client = kit.client();
        stats = new RunStats(kit);
        int size = kit.intOption("pool", 200);
        pool = new ThreadPoolExecutor(size, size, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingDeque<>() {
            @Override public boolean offer(Runnable task) { return offerFirst(task); }
        });
        kit.limits().forEach((airline, limit) -> airlinePermits.put(airline, new Semaphore(limit)));
        marginNanos = TimeUnit.MILLISECONDS.toNanos(kit.intOption("margin", 40));
    }

    @Override public CompletableFuture<Answer> search(Search search) {
        stats.search(search);
        PendingSearch pending = new PendingSearch(search);
        for (PriceKey key : pending.prices.keys()) {
            long queued = System.nanoTime();
            stats.enqueue();
            FutureTask<Void> task = new FutureTask<>(() -> pending.requestPrice(key, queued), null);
            pending.requests.add(task);
            pool.execute(task);
        }
        deadlineTimer.schedule(pending::stopAtDeadline, pending.stopAtNanos - System.nanoTime(), TimeUnit.NANOSECONDS);
        return pending.answer;
    }

    @Override public void close() throws InterruptedException {
        deadlineTimer.shutdownNow();
        stats.report();
        pool.shutdownNow();
        pool.awaitTermination(1, TimeUnit.SECONDS);
    }

    private final class PendingSearch {
        final Search search;
        final SearchPrices prices;
        final long stopAtNanos;
        final CompletableFuture<Answer> answer = new CompletableFuture<>();
        final Queue<FutureTask<Void>> requests = new ConcurrentLinkedQueue<>();
        private final AtomicInteger unfinishedKeys;
        private final AtomicInteger runningTasks = new AtomicInteger();
        private final AtomicBoolean stopped = new AtomicBoolean();
        private final AtomicBoolean answered = new AtomicBoolean();

        PendingSearch(Search search) {
            this.search = search;
            prices = new SearchPrices(search);
            stopAtNanos = search.deadlineNanos() - marginNanos;
            unfinishedKeys = new AtomicInteger(prices.keys().size());
        }

        void requestPrice(PriceKey key, long queued) {
            long started = System.nanoTime();
            runningTasks.incrementAndGet();
            try {
                fetchPrice(key);
            } catch (InterruptedException ignored) {
            } finally {
                stats.task(queued, started);
                unfinishedKeys.decrementAndGet();
                runningTasks.decrementAndGet();
                if (unfinishedKeys.get() == 0 || stopped.get()) answerIfNoTaskRunning();
            }
        }

        private void fetchPrice(PriceKey key) throws InterruptedException {
            Semaphore permits = airlinePermits.get(key.airline());
            while (!stopped.get()) {
                long timeLeft = stopAtNanos - System.nanoTime();
                if (timeLeft <= 0 || !permits.tryAcquire(timeLeft, TimeUnit.NANOSECONDS)) return;
                PriceResult result;
                try {
                    timeLeft = stopAtNanos - System.nanoTime();
                    if (stopped.get() || timeLeft <= 0) return;
                    result = client.get(key, search.id(), Duration.ofNanos(timeLeft));
                } finally {
                    permits.release();
                }
                if (result == PriceResult.TIMEOUT) stats.timeout();
                if (result.ok()) {
                    prices.record(key, result);
                    return;
                }
                if (result.kind() != PriceResult.Kind.ERR) return;
            }
        }

        void stopAtDeadline() {
            stopped.set(true);
            for (FutureTask<Void> request : requests) {
                if (request.cancel(false)) pool.remove(request);
            }
            answerIfNoTaskRunning();
        }

        private void answerIfNoTaskRunning() {
            if (runningTasks.get() == 0 && answered.compareAndSet(false, true)) answer.complete(prices.toAnswer());
        }
    }
}
