package lab3;

import lab3.Answer.RouteResult;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

public abstract class StudentAggregator implements Aggregator {
    private final AirlineClient client;
    private final ExecutorService executor;
    private final Map<String, Semaphore> limits = new HashMap<>();
    private final long reserveNanos;

    protected StudentAggregator(Kit kit, ExecutorService executor) {
        this.executor = executor;
        client = kit.client();
        reserveNanos = TimeUnit.MILLISECONDS.toNanos(kit.intOption("reserveMs", 10));
        kit.limits().forEach((airline, limit) -> limits.put(airline, new Semaphore(limit)));
    }

    @Override
    public CompletableFuture<Answer> search(Search search) {
        var requests = new LinkedHashMap<PriceKey, FutureTask<PriceResult>>();
        for (Search.Route route : search.routes()) {
            for (Flight flight : route.flights()) {
                requests.computeIfAbsent(flight.priceKey(),
                        key -> new FutureTask<>(() -> requestPrice(search, key)));
            }
        }

        var finished = requests.values().stream()
                .map(task -> CompletableFuture.runAsync(task, executor))
                .toArray(CompletableFuture[]::new);
        long timeout = search.remainingNanos() - reserveNanos;

        return CompletableFuture.allOf(finished)
                .completeOnTimeout(null, timeout, TimeUnit.NANOSECONDS)
                .thenApply(ignored -> finishSearch(search, requests));
    }

    private Answer finishSearch(Search search, Map<PriceKey, FutureTask<PriceResult>> requests) {
        requests.values().forEach(task -> task.cancel(true));
        for (var task : requests.values()) {
            if (task.state() == Future.State.FAILED) {
                throw new CompletionException(task.exceptionNow());
            }
        }
        var routes = search.routes().stream().map(route -> priceRoute(route, requests)).toList();
        return Answer.of(search, routes);
    }

    private PriceResult requestPrice(Search search, PriceKey key) throws InterruptedException {
        Semaphore limit = limits.get(key.airline());
        long remaining = search.remainingNanos() - reserveNanos;
        if (remaining <= 0 || !limit.tryAcquire(remaining, TimeUnit.NANOSECONDS)) {
            return PriceResult.TIMEOUT;
        }
        try {
            while (true) {
                remaining = search.remainingNanos() - reserveNanos;
                if (remaining <= 0) {
                    return PriceResult.TIMEOUT;
                }
                PriceResult result = client.get(key, search.id(), Duration.ofNanos(remaining));
                if (result.kind() != PriceResult.Kind.ERR) {
                    return result;
                }
            }
        } finally {
            limit.release();
        }
    }

    private RouteResult priceRoute(Search.Route route, Map<PriceKey, FutureTask<PriceResult>> requests) {
        int total = 0;
        boolean missing = false;
        for (Flight flight : route.flights()) {
            var task = requests.get(flight.priceKey());
            PriceResult result = task.isCancelled() ? PriceResult.TIMEOUT : task.resultNow();
            if (!result.ok()) {
                missing = true;
                continue;
            }
            int price = result.priceOf(flight.id());
            if (price == -1) {
                return RouteResult.NO_SEATS;
            }
            total += price;
        }
        return missing ? RouteResult.UNPRICED : RouteResult.priced(total);
    }

    @Override
    public void close() {
        executor.close();
    }
}
