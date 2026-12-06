package lab3.aggregator;

import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A non-blocking counting semaphore for the asynchronous aggregator. Acquire returns a
 * {@link CompletableFuture} that completes when a permit is available; it never blocks the
 * caller (important because the caller runs on the airline client's reader thread).
 */
public final class AsyncSemaphore {

    private static final CompletableFuture<Void> COMPLETED = CompletableFuture.completedFuture(null);

    private final AtomicInteger permits;
    private final Queue<CompletableFuture<Void>> waiters = new ConcurrentLinkedQueue<>();

    public AsyncSemaphore(int permits) {
        this.permits = new AtomicInteger(permits);
    }

    public CompletableFuture<Void> acquire() {
        while (true) {
            int current = this.permits.get();
            if (current > 0) {
                if (this.permits.compareAndSet(current, current - 1)) {
                    return AsyncSemaphore.COMPLETED;
                }
            } else {
                CompletableFuture<Void> future = new CompletableFuture<>();
                this.waiters.add(future);
                this.drain();
                return future;
            }
        }
    }

    public void release() {
        this.permits.incrementAndGet();
        this.drain();
    }

    private void drain() {
        while (true) {
            int current = this.permits.get();
            if (current <= 0 || this.waiters.peek() == null) {
                return;
            }
            if (!this.permits.compareAndSet(current, current - 1)) {
                continue;
            }
            CompletableFuture<Void> next = this.waiters.poll();
            if (next == null) {
                this.permits.incrementAndGet();
                continue;
            }
            if (!next.complete(null)) {
                this.permits.incrementAndGet();
            }
        }
    }
}