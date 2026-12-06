package lab3.aggregator;

import lab3.Aggregator;
import lab3.AirlineClient;
import lab3.Answer;
import lab3.Flight;
import lab3.Kit;
import lab3.PriceCall;
import lab3.PriceKey;
import lab3.PriceResult;
import lab3.Search;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Asynchronous stage-2 aggregator: one non-blocking airline request per unique {@link PriceKey},
 * chained with {@link CompletableFuture} and gated per-airline by an {@link AsyncSemaphore}.
 * A deadline timer cancels the still-in-flight requests (real {@link PriceCall#cancel()}, not the
 * future) and completes the answer.
 */
public class AsyncAggregator implements Aggregator {

    private static final long MARGIN_NANOS = 15_000_000L;

    private final ExecutorService workers;
    private final Map<String, AsyncSemaphore> limits;
    private final AirlineClient client;
    private final ScheduledThreadPoolExecutor timer;

    public AsyncAggregator(Kit kit) {
        this.client = kit.client();
        this.workers = Executors.newFixedThreadPool(
                kit.intOption("pool", Runtime.getRuntime().availableProcessors()));
        this.limits = kit.limits().entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        e -> new AsyncSemaphore(e.getValue())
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
        CompletableFuture<Answer> result = new CompletableFuture<>();
        Map<PriceKey, PriceCall> activeCalls = new ConcurrentHashMap<>();
        List<CompletableFuture<Void>> permits = new ArrayList<>(keys.size());
        List<CompletableFuture<?>> tasks = new ArrayList<>(keys.size());
        AtomicBoolean done = new AtomicBoolean();

        for (PriceKey key : keys) {
            CompletableFuture<Void> permit = this.limits.get(key.airline()).acquire();
            permits.add(permit);
            tasks.add(permit.thenComposeAsync(
                    v -> this.fetchWithRetry(key, s, activeCalls, done)
                            .thenAccept(res -> {
                                if (res != null && res.ok()) {
                                    results.put(key, res);
                                }
                            })
                            .whenComplete((r, err) -> this.limits.get(key.airline()).release()),
                    this.workers
            ));
        }

        CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new)).thenRun(() -> {
            if (done.compareAndSet(false, true)) {
                result.complete(RouteResultUtils.buildAnswer(s, results));
            }
        });

        ScheduledFuture<?> deadlineTask = this.timer.schedule(() -> {
            if (done.compareAndSet(false, true)) {
                permits.forEach(p -> p.cancel(false));
                activeCalls.forEach((key, call) -> {
                    if (!call.cancel()) {
                        try {
                            PriceResult res = call.future().getNow(null);
                            if (res != null && res.ok()) {
                                results.put(key, res);
                            }
                        } catch (CancellationException | CompletionException ignored) {
                        }
                    }
                });
                result.complete(RouteResultUtils.buildAnswer(s, results));
            }
        }, Math.max(0, s.remainingNanos() - AsyncAggregator.MARGIN_NANOS), TimeUnit.NANOSECONDS);
        result.thenRun(() -> deadlineTask.cancel(false));

        return result;
    }

    @Override
    public void close() throws Exception {
        this.timer.shutdownNow();
        this.workers.close();
    }

    private CompletableFuture<PriceResult> fetchWithRetry(
            PriceKey key,
            Search s,
            Map<PriceKey, PriceCall> activeCalls,
            AtomicBoolean done
    ) {
        if (done.get() || s.remainingNanos() <= AsyncAggregator.MARGIN_NANOS) {
            return CompletableFuture.completedFuture(null);
        }
        PriceCall call = this.client.getAsync(key, s.id());
        activeCalls.put(key, call);
        if (done.get()) {
            activeCalls.remove(key, call);
            call.cancel();
            return CompletableFuture.completedFuture(null);
        }

        return call.future().thenComposeAsync(res -> {
            activeCalls.remove(key, call);
            if (res.kind() == PriceResult.Kind.ERR && s.remainingNanos() > AsyncAggregator.MARGIN_NANOS) {
                return this.fetchWithRetry(key, s, activeCalls, done);
            }
            return CompletableFuture.completedFuture(res);
        }, this.workers);
    }
}