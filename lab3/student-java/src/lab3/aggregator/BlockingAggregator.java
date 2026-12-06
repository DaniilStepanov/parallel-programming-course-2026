package lab3.aggregator;

import lab3.Aggregator;
import lab3.AirlineClient;
import lab3.Answer;
import lab3.Flight;
import lab3.Kit;
import lab3.PriceKey;
import lab3.PriceResult;
import lab3.Search;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Blocking stage-2 aggregator: a fixed-size pool of worker threads each call
 * {@link AirlineClient#get} (which cancels via timeout/interrupt), gated per-airline by a
 * {@link Semaphore}. A deadline timer completes the answer if the workers are too slow.
 */
public class BlockingAggregator implements Aggregator {

    /** Stop issuing new requests this much before the deadline (ms-scale overhead of cancel + answer build). */
    private static final long SOFT_MARGIN_NANOS = 15_000_000L;
    /** Hard stop to assemble the answer before the deadline. */
    private static final long HARD_MARGIN_NANOS = 10_000_000L;

    private final ExecutorService workers;
    private final Map<String, Semaphore> limits;
    private final AirlineClient client;
    private final ScheduledThreadPoolExecutor timer;

    public BlockingAggregator(Kit kit) {
        this.client = kit.client();
        this.workers = Executors.newFixedThreadPool(kit.intOption("pool", 200));
        this.limits = kit.limits().entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        e -> new Semaphore(e.getValue())
                ));
        this.timer = new ScheduledThreadPoolExecutor(1);
        this.timer.setRemoveOnCancelPolicy(true);
    }

    @Override
    public CompletableFuture<Answer> search(Search s) {
        Set<PriceKey> keys = s.routes().stream()
                .flatMap(r -> r.flights().stream())
                .map(Flight::priceKey)
                .collect(Collectors.toUnmodifiableSet());
        if (keys.isEmpty()) {
            return CompletableFuture.completedFuture(Answer.of(s, List.of()));
        }

        Map<PriceKey, PriceResult> results = new ConcurrentHashMap<>();
        AtomicInteger remaining = new AtomicInteger(keys.size());
        CompletableFuture<Answer> result = new CompletableFuture<>();

        List<Future<?>> tasks = new ArrayList<>(keys.size());
        for (PriceKey key : keys) {
            tasks.add(this.workers.submit(() -> this.fetchOne(s, key, results, remaining, result)));
        }

        ScheduledFuture<?> deadlineTask = this.timer.schedule(() -> {
            if (!result.isDone()) {
                tasks.forEach(f -> f.cancel(true));
                this.finish(s, results, remaining, result, true);
            }
        }, Math.max(0, s.remainingNanos() - BlockingAggregator.HARD_MARGIN_NANOS), TimeUnit.NANOSECONDS);
        result.thenRun(() -> deadlineTask.cancel(false));

        return result;
    }

    private void fetchOne(
            Search s,
            PriceKey key,
            Map<PriceKey, PriceResult> results,
            AtomicInteger remaining,
            CompletableFuture<Answer> result
    ) {
        PriceResult priceResult = null;
        boolean acquired = false;
        try {
            Semaphore limit = this.limits.get(key.airline());
            long wait = s.remainingNanos() - BlockingAggregator.SOFT_MARGIN_NANOS;
            if (limit.tryAcquire(Math.max(0, wait), TimeUnit.NANOSECONDS)) {
                acquired = true;
                if (s.remainingNanos() > BlockingAggregator.SOFT_MARGIN_NANOS) {
                    do {
                        priceResult = this.client.get(
                                key, s.id(), s.remaining().minusNanos(BlockingAggregator.SOFT_MARGIN_NANOS));
                    } while (priceResult.kind() == PriceResult.Kind.ERR
                            && s.remainingNanos() > BlockingAggregator.SOFT_MARGIN_NANOS);
                }
            }
        } catch (InterruptedException ignored) {
            // interrupted by the deadline timer; nothing more to do
        } finally {
            if (acquired) {
                this.limits.get(key.airline()).release();
            }
            if (priceResult != null && priceResult.ok()) {
                results.put(key, priceResult);
            }
            this.finish(s, results, remaining, result, false);
        }
    }

    private void finish(
            Search s,
            Map<PriceKey, PriceResult> results,
            AtomicInteger remaining,
            CompletableFuture<Answer> result,
            boolean force
    ) {
        if (remaining.decrementAndGet() != 0 && !force) {
            return;
        }
        result.complete(RouteResultUtils.buildAnswer(s, results));
    }

    @Override
    public void close() throws Exception {
        this.timer.shutdownNow();
        this.workers.close();
    }
}