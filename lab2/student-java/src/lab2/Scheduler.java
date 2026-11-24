package lab2;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/* Этап 1: планировщик, который ведёт настоящие потоки строго по одному (передача хода через семафоры).
 * Этап 2: обнаружение deadlock в главном цикле и корректное завершение застрявших потоков.
 * Внутреннее устройство (свои классы, семафоры, вспомогательные методы для Shared и SchedLock) придумываете сами. */
public final class Scheduler {
    private static final ThreadLocal<Scheduler> SCHEDULER = new ThreadLocal<>();
    /**
     * Лог прогона: строки "<поток>  <операция>", например "A  lock mu", "A  balance -> 100".
     */
    final List<String> log = new ArrayList<>();
    /** Если true, каждая операция с общими данными добавляет строку в log. Выставляет runner. */
    boolean logging;
    /** null, если deadlock не было; иначе "held={a:A, b:B}" (этап 2). */
    String deadlock;

    private final LinkedHashMap<Integer, Thread> threads;
    private final Map<Integer, Status> statusByThread;
    private final StringBuilder trace = new StringBuilder();
    private char threadName = 'A';
    private int activeThread = -1;
    private volatile Strategy currentSchedulingStrategy;

    public Scheduler() {
        threads = new LinkedHashMap<>();
        statusByThread = new LinkedHashMap<>();
    }

    /** Зарегистрировать поток. Потоки получают буквы A, B, C… в порядке вызова spawn. */
    public void spawn(Runnable body) {
        int currentTreadName = threadName;
        statusByThread.put(currentTreadName, Status.WAITING_STEP);
        threads.put(currentTreadName, new Thread(() -> {
            SCHEDULER.set(this);
            waitStep(currentTreadName, this);
            body.run();
            statusByThread.put(currentTreadName, Status.DONE);
            run(currentSchedulingStrategy);
        }, String.valueOf((char) currentTreadName)));
        threadName++;
    }

    /** Запустить потоки и вести их по одному: на каждой паузе спросить strategy.pick(enabled, last). */
    public void run(Strategy strategy) {
        boolean isFirstRun = activeThread < 0;
        currentSchedulingStrategy = strategy;
        var enabledThreads = statusByThread.entrySet()
                .stream()
                .filter(entry -> entry.getValue() == Status.WAITING_STEP)
                .map(Map.Entry::getKey)
                .toList();
        if (!enabledThreads.isEmpty()) {
            activeThread = strategy.pick(enabledThreads, activeThread);
            statusByThread.put(activeThread, Status.RUNNING);
        }
        if (isFirstRun) {
            for (Map.Entry<Integer, Thread> entry : threads.entrySet()) {
                Integer _ = entry.getKey();
                Thread thread = entry.getValue();
                thread.start();
                try {
                    thread.join();
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }
        }
    }

    /** Трасса прогона: буквы потоков, выбранных во всех решениях подряд, например "AAAABB". */
    public String traceString() {
        return trace.toString();
    }

    private static void waitStep(int threadNum, Scheduler scheduler) {
        while (scheduler.statusByThread.get(threadNum) == Status.WAITING_STEP) {
            if (scheduler.statusByThread.get(threadNum) == Status.RUNNING) {
                break;
            }
        }
    }

    public static void pause(String operation) {
        Scheduler scheduler = SCHEDULER.get();
        String currentThreadName = Thread.currentThread().getName();
        int threadNum = currentThreadName.charAt(0);
        scheduler.trace.append(currentThreadName);
        scheduler.statusByThread.put(threadNum, Status.WAITING_STEP);
        if (scheduler.logging) {
            scheduler.log.add(currentThreadName + " " + operation);
        }
        scheduler.run(scheduler.currentSchedulingStrategy);
        waitStep(threadNum, scheduler);
    }

    /** window() из тестовых программ: пауза перед следующей операцией с общими данными обязательна. */
    public static void point() {
        Scheduler scheduler = SCHEDULER.get();
        if (scheduler.logging) {
            String currentThreadName = Thread.currentThread().getName();
            scheduler.log.add(currentThreadName + " window");
        }
    }

    /** Ждать, пока cond не станет true. До этого поток не попадает в enabled. */
    public static void await(BooleanSupplier cond) {
        while (true) {
            if (cond.getAsBoolean()) {
                break;
            }
        }
    }
}
