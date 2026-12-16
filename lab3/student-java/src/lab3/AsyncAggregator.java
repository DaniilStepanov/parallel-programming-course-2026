package lab3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class AsyncAggregator implements Aggregator {
    private final AirlineClient client;
    private final RunStats stats;
    private final ScheduledExecutorService deadlineTimer = Executors.newSingleThreadScheduledExecutor();
    private final Map<String, AirlineGate> airlineGates = new HashMap<>();
    private final long marginNanos;
    private final AirlineGate clientSlots;

    public AsyncAggregator(Kit kit) {
        client = kit.client();
        stats = new RunStats(kit);
        kit.limits().forEach((airline, limit) -> airlineGates.put(airline, new AirlineGate(limit)));
        clientSlots = new AirlineGate(kit.intOption("inflight", 512));
        marginNanos = TimeUnit.MILLISECONDS.toNanos(kit.intOption("margin", 40));
    }

    @Override public CompletableFuture<Answer> search(Search search) {
        stats.search(search);
        PendingSearch pending = new PendingSearch(search);
        for (PriceKey key : pending.prices.keys()) pending.requestPrice(key);
        deadlineTimer.schedule(pending::finish, pending.stopAtNanos - System.nanoTime(), TimeUnit.NANOSECONDS);
        return pending.answer;
    }

    @Override public void close() {
        deadlineTimer.shutdownNow();
        stats.report();
    }

    private final class PendingSearch {
        final Search search;
        final SearchPrices prices;
        final long stopAtNanos;
        final CompletableFuture<Answer> answer = new CompletableFuture<>();
        private final AtomicInteger unfinishedKeys;
        private final Set<PriceCall> callsInFlight = new HashSet<>();
        private boolean stopped;

        PendingSearch(Search search) {
            this.search = search;
            prices = new SearchPrices(search);
            stopAtNanos = search.deadlineNanos() - marginNanos;
            unfinishedKeys = new AtomicInteger(prices.keys().size());
        }

        void requestPrice(PriceKey key) {
            stats.enqueue();
            long queued = System.nanoTime();
            AirlineGate airline = airlineGates.get(key.airline());
            airline.submit(stopAtNanos, () -> {
                if (System.nanoTime() >= stopAtNanos) {
                    keyFinished();
                    return false;
                }
                clientSlots.submit(stopAtNanos, () -> {
                    if (startCall(key, queued)) return true;
                    airline.release();
                    return false;
                });
                return true;
            });
        }

        private boolean startCall(PriceKey key, long queued) {
            long started = System.nanoTime();
            PriceCall call;
            synchronized (this) {
                if (stopped || System.nanoTime() >= stopAtNanos) call = null;
                else {
                    call = client.getAsync(key, search.id());
                    callsInFlight.add(call);
                }
            }
            if (call == null) {
                keyFinished();
                return false;
            }
            call.future().whenComplete((result, error) -> {
                if (error instanceof java.util.concurrent.CancellationException) stats.timeout();
                stats.task(queued, started);
                callCompleted(key, call, result);
            });
            return true;
        }

        private void callCompleted(PriceKey key, PriceCall call, PriceResult result) {
            boolean retry;
            boolean drained;
            synchronized (this) {
                if (result != null && result.ok()) prices.record(key, result);
                callsInFlight.remove(call);
                drained = stopped && callsInFlight.isEmpty();
                retry = !stopped && result != null && result.kind() == PriceResult.Kind.ERR
                        && System.nanoTime() < stopAtNanos;
            }
            clientSlots.release();
            airlineGates.get(key.airline()).release();
            if (drained) answer.complete(prices.toAnswer());
            if (retry) requestPrice(key);
            else keyFinished();
        }

        private void keyFinished() {
            if (unfinishedKeys.decrementAndGet() == 0) finish();
        }

        void finish() {
            List<PriceCall> callsToCancel;
            synchronized (this) {
                if (stopped) return;
                stopped = true;
                callsToCancel = new ArrayList<>(callsInFlight);
            }
            if (callsToCancel.isEmpty()) answer.complete(prices.toAnswer());
            for (PriceCall call : callsToCancel) call.cancel();
        }
    }
}
