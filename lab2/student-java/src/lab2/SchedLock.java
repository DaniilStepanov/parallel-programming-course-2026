package lab2;

import java.util.Objects;

import static lab2.Status.TRY_LOCK;

/* Этап 2: лок, о котором знает планировщик. Поток, ждущий занятый лок, не попадает в enabled;
 * обычный synchronized / ReentrantLock здесь нельзя — поток уснёт с ходом в руках и всё зависнет.
 * Лог: "lock <имя>", "unlock <имя>". Планировщик должен знать все локи, чтобы печатать held={a:A, b:B}. */
public final class SchedLock {
    final String name;
    private final Scheduler scheduler;

    /** Создаётся в setup() тестовой программы; зарегистрируйте лок в планировщике s. */
    public SchedLock(Scheduler s, String name) {
        this.name = name;
        this.scheduler = s;
        s.addLock(this);
    }

    /** Пауза; если лок занят — ждать, не участвуя в выборе; затем стать владельцем. */
    public void lock() {
        int threadNum = Thread.currentThread().getName().charAt(0);
        scheduler.tryingToGetLock.put(threadNum, name);

        boolean first = scheduler.firstOperation.get(threadNum);
        boolean touched = scheduler.operationSincePause.get(threadNum);
        boolean busy = scheduler.lockOwners.containsKey(name);

        if (first || touched || busy) {
            scheduler.waitStep(threadNum, TRY_LOCK);
        }

        scheduler.tryingToGetLock.remove(threadNum);
        scheduler.lockOwners.put(name, threadNum);

        Scheduler.operationDone("lock " + name);
    }

    /** Пауза; освободить лок, ждавшие потоки снова могут быть выбраны. */
    public void unlock() {
        if (scheduler.cancelled) {
            return;
        }

        Scheduler.beforeOperation();

        int threadNum = Thread.currentThread().getName().charAt(0);
        Integer owner = scheduler.lockOwners.get(name);

        if (!Objects.equals(owner, threadNum)) {
            throw new IllegalMonitorStateException(
                    "Thread " + (char) threadNum + " does not own " + name
            );
        }

        scheduler.lockOwners.remove(name);
        Scheduler.operationDone("unlock " + name);
    }
}
