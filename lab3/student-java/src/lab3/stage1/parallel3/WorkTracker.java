package lab3.stage1.parallel3;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Считает выполненную работу по потокам (для графика «работа каждого потока»).
 * Задачи Fork/Join «кочуют» между потоками (work-stealing), поэтому копим по
 * {@code Thread.currentThread().getId()}.
 */
public final class WorkTracker {
    private final ConcurrentHashMap<Long, LongAdder> byThread = new ConcurrentHashMap<>();

    public void add(long work) {
        long threadId = Thread.currentThread().threadId();
        byThread.computeIfAbsent(threadId, k -> new LongAdder()).add(work);
    }

    /** Поток -> суммарная работа (отсортировано по id потока). */
    public Map<Long, Long> snapshot() {
        Map<Long, Long> out = new TreeMap<>();
        byThread.forEach((threadId, adder) -> out.put(threadId, adder.sum()));
        return out;
    }
}
