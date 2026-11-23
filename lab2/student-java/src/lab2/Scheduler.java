package lab2;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/* Этап 1: планировщик, который ведёт настоящие потоки строго по одному (передача хода через семафоры).
 * Этап 2: обнаружение deadlock в главном цикле и корректное завершение застрявших потоков.
 * Внутреннее устройство (свои классы, семафоры, вспомогательные методы для Shared и SchedLock) придумываете сами. */
public final class Scheduler {
    private static final Map<String, ThreadLocal<?>> THREADS_VARS = new ConcurrentHashMap<>();
    private static final Map<String, ThreadLocal>
    /**
     * Лог прогона: строки "<поток>  <операция>", например "A  lock mu", "A  balance -> 100".
     */
    final List<String> log = new ArrayList<>();
    /** Если true, каждая операция с общими данными добавляет строку в log. Выставляет runner. */
    boolean logging;
    /** null, если deadlock не было; иначе "held={a:A, b:B}" (этап 2). */
    String deadlock;

    private final LinkedHashMap<Integer, Thread> threads;
    private final StringBuilder trace = new StringBuilder();
    private char currentThread = (char) -1;
    private char threadName = 'A';

    public Scheduler() {threads = new LinkedHashMap<>();}

    /** Зарегистрировать поток. Потоки получают буквы A, B, C… в порядке вызова spawn. */
    public void spawn(Runnable body) {
        threads.put((int) threadName, new Thread(body, String.valueOf(threadName)));
        threadName++;
    }

    /** Запустить потоки и вести их по одному: на каждой паузе спросить strategy.pick(enabled, last). */
    public void run(Strategy strategy) {
        int threadsCount = threads.size();
        threads.forEach((threadNum, thread) -> thread.start());
//        for (int i = 0; i < threadsCount; i++) {
//            if (currentThread > 0) {
//                try {
//                    threads.get(currentThread).join();
//                    threads.remove(currentThread);
//                } catch (InterruptedException e) {
//                    throw new RuntimeException(e);
//                }
//            }
//            currentThread = strategy.pick(threads.keySet().stream().toList(), currentThread);
//            trace.append((char) currentThread);
//            threads.get(currentThread).start();
//        }
    }

    /** Трасса прогона: буквы потоков, выбранных во всех решениях подряд, например "AAAABB". */
    public String traceString() {
        return trace.toString();
    }

    /** window() из тестовых программ: пауза перед следующей операцией с общими данными обязательна. */
    public static void point() {
        try {
            Thread.sleep(1);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    /** Ждать, пока cond не станет true. До этого поток не попадает в enabled. */
    public static void await(BooleanSupplier cond) {
        while (!cond.getAsBoolean()) {
            point();
        }
    }

}
