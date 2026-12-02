package lab2;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;

import static lab2.Status.DONE;
import static lab2.Status.RUNNING;
import static lab2.Status.WAITING_CONDITION;
import static lab2.Status.WAITING_STEP;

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
    final Map<Integer, Status> statusByThread;
    final Map<String, SchedLock> schedLocks;
    final Map<String, Integer> lockOwners;
    final Map<Integer, String> tryingToGetLock;
    private final LinkedHashMap<Integer, Thread> threads;
    private final StringBuilder trace = new StringBuilder();
    private final Map<Integer, Semaphore> threadPermits = new LinkedHashMap<>();
    private final Semaphore schedulerPermit = new Semaphore(0);
    private final Map<Integer, BooleanSupplier> waitingConditions = new LinkedHashMap<>();
    final Map<Integer, Boolean> operationSincePause = new LinkedHashMap<>();
    final Map<Integer, Boolean> firstOperation = new LinkedHashMap<>();

    private char threadName = 'A';
    private int activeThread = -1;
    volatile boolean cancelled;
    private volatile Throwable workerFailure;
    private boolean started;

    public Scheduler() {
        threads = new LinkedHashMap<>();
        statusByThread = new LinkedHashMap<>();
        schedLocks = new LinkedHashMap<>();
        lockOwners = new ConcurrentHashMap<>();
        tryingToGetLock = new ConcurrentHashMap<>();
    }

    /** Зарегистрировать поток. Потоки получают буквы A, B, C… в порядке вызова spawn. */
    public void spawn(Runnable body) {
        int threadNum = threadName++;
        firstOperation.put(threadNum, true);
        threadPermits.put(threadNum, new Semaphore(0));
        operationSincePause.put(threadNum, false);

        Thread thread = new Thread(() -> {
            SCHEDULER.set(this);

            try {
                body.run();
            } catch (RunCancelled ignored) {
            } catch (Throwable error) {
                workerFailure = error;
            } finally {
                statusByThread.put(threadNum, DONE);
                schedulerPermit.release();
                SCHEDULER.remove();
            }
        }, String.valueOf((char) threadNum));

        threads.put(threadNum, thread);
    }

    /** Запустить потоки и вести их по одному: на каждой паузе спросить strategy.pick(enabled, last). */
    public void run(Strategy strategy) {
        if (started) {
            throw new IllegalStateException("Scheduler already started");
        }
        started = true;

        for (Thread thread : threads.values()) {
            thread.start();
            schedulerPermit.acquireUninterruptibly();

            if (workerFailure != null) {
                break;
            }
        }

        while (workerFailure == null) {
            boolean allDone = statusByThread.values()
                                            .stream()
                                            .allMatch(status -> status == DONE);

            if (allDone) {
                break;
            }

            List<Integer> enabledThreads = statusByThread.entrySet()
                                                         .stream()
                                                         .filter(this::isEnabledThread)
                                                         .map(Map.Entry::getKey)
                                                         .toList();

            if (enabledThreads.isEmpty()) {
                cancelled = true;
                deadlock = formatHeldLocks();
                threadPermits.values().forEach(Semaphore::release);
                threads.forEach((_, thread) -> {
                    try {
                        thread.join();
                    } catch (InterruptedException e) {
                        throw new RuntimeException(e);
                    }
                });
                break;
            }

            int next = strategy.pick(enabledThreads, activeThread);

            if (!enabledThreads.contains(next)) {
                throw new IllegalArgumentException(
                        "Strategy selected a disabled thread: " + (char) next
                );
            }

            activeThread = next;
            trace.append((char) next);
            statusByThread.put(next, RUNNING);

            threadPermits.get(next).release();
            schedulerPermit.acquireUninterruptibly();
        }
    }

    /** Трасса прогона: буквы потоков, выбранных во всех решениях подряд, например "AAAABB". */
    public String traceString() {
        return trace.toString();
    }

    public void addLock(SchedLock lock) {
        schedLocks.put(lock.name, lock);
    }

    /** window() из тестовых программ: пауза перед следующей операцией с общими данными обязательна. */
    public static void point() {
        operationDone("window");
    }

    /** Ждать, пока cond не станет true. До этого поток не попадает в enabled. */
    public static void await(BooleanSupplier condition) {
        Scheduler scheduler = SCHEDULER.get();
        int threadNum = Thread.currentThread().getName().charAt(0);

        scheduler.waitingConditions.put(threadNum, condition);

        boolean first = scheduler.firstOperation.get(threadNum);
        boolean touched = scheduler.operationSincePause.get(threadNum);

        if (first || touched || !condition.getAsBoolean()) {
            scheduler.waitStep(threadNum, WAITING_CONDITION);
        }

        scheduler.waitingConditions.remove(threadNum);
        operationDone("await done");
    }


    private boolean isEnabledThread(Map.Entry<Integer, Status> entry) {
        int threadNum = entry.getKey();
        Status status = entry.getValue();

        return switch (status) {
            case WAITING_STEP -> true;

            case TRY_LOCK -> {
                String lockName = tryingToGetLock.get(threadNum);

                if (lockName == null) {
                    throw new IllegalStateException(
                            "Missing lock request for " + (char) threadNum
                    );
                }

                yield !lockOwners.containsKey(lockName);
            }

            case WAITING_CONDITION -> {
                BooleanSupplier condition = waitingConditions.get(threadNum);

                if (condition == null) {
                    throw new IllegalStateException(
                            "Missing condition for " + (char) threadNum
                    );
                }

                yield condition.getAsBoolean();
            }

            case RUNNING, DONE -> false;
        };
    }

    static void beforeOperation() {
        Scheduler scheduler = SCHEDULER.get();
        int threadNum = Thread.currentThread().getName().charAt(0);

        boolean first = scheduler.firstOperation.get(threadNum);
        boolean touched = scheduler.operationSincePause.get(threadNum);

        if (first || touched) {
            scheduler.waitStep(threadNum, WAITING_STEP);
        }
    }

    static void operationDone(String operation) {
        Scheduler scheduler = SCHEDULER.get();
        int threadNum = Thread.currentThread().getName().charAt(0);

        scheduler.operationSincePause.put(threadNum, true);

        if (scheduler.logging && !scheduler.cancelled) {
            scheduler.log.add((char) threadNum + "  " + operation);
        }
    }

    private String formatHeldLocks() {
        List<String> held = new ArrayList<>();

        for (String lockName : schedLocks.keySet()) {
            Integer owner = lockOwners.get(lockName);

            if (owner != null) {
                held.add(lockName + ":" + (char) owner.intValue());
            }
        }

        return "held={" + String.join(", ", held) + "}";
    }

    void waitStep(int threadNum, Status status) {
        if (cancelled) {
            throw new RunCancelled();
        }

        statusByThread.put(threadNum, status);

        // Сообщили планировщику, что готовы к следующему решению.
        schedulerPermit.release();

        // Ждём, пока планировщик выберет именно этот поток.
        threadPermits.get(threadNum).acquireUninterruptibly();

        if (cancelled) {
            throw new RunCancelled();
        }

        firstOperation.put(threadNum, false);
        operationSincePause.put(threadNum, false);
    }

}
