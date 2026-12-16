package lab3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.BooleanSupplier;

final class AirlineGate {
    private final int limit;
    private int requestsInFlight;
    private record Waiting(long deadline, BooleanSupplier action) {}
    private final Deque<Waiting> waitingRequests = new ArrayDeque<>();

    AirlineGate(int limit) {
        if (limit <= 0) throw new IllegalArgumentException("limit must be positive");
        this.limit = limit;
    }

    void submit(long deadline, BooleanSupplier request) {
        synchronized (this) {
            if (requestsInFlight == limit) {
                waitingRequests.addLast(new Waiting(deadline, request));
                return;
            }
            requestsInFlight++;
        }
        if (!request.getAsBoolean()) release();
    }

    void release() {
        while (true) {
            Waiting next;
            synchronized (this) {
                Waiting oldest = waitingRequests.peekFirst();
                next = oldest != null && oldest.deadline() <= System.nanoTime()
                        ? waitingRequests.pollFirst() : waitingRequests.pollLast();
                if (next == null) {
                    requestsInFlight--;
                    return;
                }
            }
            if (next.action().getAsBoolean()) return;
        }
    }
}
