import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.EOFException;
import java.net.SocketException;
import java.util.*;

public final class Main {
    interface Job { void run() throws Exception; }
    static @NotNull Thread start(@NotNull String name, @NotNull Job job) {
        Thread t = new Thread(() -> {
            try { job.run(); }
            catch (Throwable failure) {
                System.err.println(Thread.currentThread().getName() + ": " + failure);
                System.exit(1);
            }
        }, name);
        t.start();
        return t;
    }

    static void mapper(@NotNull String host, int port, int parts, int level) throws Exception {
        while (true) {
            try (Broker b = new Broker(host, port)) {
                try {
                    @Nullable Broker.Chunk chunk;
                    while ((chunk = b.poll()) != null) StudentWorker.map(chunk, parts, level, b);
                    return;
                } catch (EOFException | SocketException lost) {
                    // После разрыва заново берём чанк, а не повторяем последнюю команду.
                }
            }
        }
    }

    public static void main(@NotNull String @NotNull [] args) throws Exception {
        if (args.length != 5) throw new IllegalArgumentException("HOST PORT NMAP NPART LEVEL");
        String host = args[0];
        int port = Integer.parseInt(args[1]), maps = Integer.parseInt(args[2]);
        int parts = Integer.parseInt(args[3]), level = Integer.parseInt(args[4]);
        if (level == 0) { try (Broker b = new Broker(host, port)) { b.ping(); } return; }
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < maps; i++) threads.add(start("Map-" + i, () -> mapper(host, port, parts, level)));
        for (int i = 0; i < parts; i++) {
            int part = i;
            threads.add(start("Reduce-" + i, () -> {
                try (Broker b = new Broker(host, port)) { StudentWorker.reduce(part, level, b); }
            }));
        }
        for (Thread t : threads) t.join();
    }
}
