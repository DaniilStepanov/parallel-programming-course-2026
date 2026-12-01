package lab3.stage1;

import lab3.Schedule;
import lab3.stage1.parallel1.RouteSolverParallel;
import lab3.stage1.parallel2.RouteSolverForkJoin;
import lab3.stage1.parallel3.RouteSolverFine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Этап 1: поиск 10 самых дешёвых маршрутов по расписанию.
 *
 * <p>Запуск:
 * <pre>
 * java -cp out lab3.stage1.Stage1 &lt;schedule.bin&gt; &lt;queries.txt&gt; &lt;output.txt&gt; [impl] [threads] [threshold]
 * </pre>
 * где {@code impl} — {@code sequential} (по умолчанию), {@code parallel1}, {@code parallel2} или
 * {@code parallel3}. Если 4-м аргументом передать число, работает старый вид вызова:
 * {@code threads == 1} → последовательная, иначе {@code parallel1}.
 */
public final class Stage1 {
    private static final int DEFAULT_THREADS = 12;
    private static final int DEFAULT_THRESHOLD = 1;

    public static void main(String[] args) {
        if (args.length < 3) {
            System.err.println("Использование: java lab3.stage1.Stage1 <schedule.bin> <queries.txt> <output.txt> [impl] [threads] [threshold]");
            return;
        }
        Path schedulePath = Path.of(args[0]);
        Path queriesPath = Path.of(args[1]);
        Path resultPath = Path.of(args[2]);

        String impl = "sequential";
        int threadCount = 1;
        int threshold = DEFAULT_THRESHOLD;

        if (args.length >= 4) {
            if (isInteger(args[3])) {                  // старый вид: 4-й аргумент — число потоков
                threadCount = Integer.parseInt(args[3]);
                impl = threadCount == 1 ? "sequential" : "parallel1";
            } else {
                impl = args[3];
                threadCount = args.length >= 5 ? Integer.parseInt(args[4]) : DEFAULT_THREADS;
                threshold = args.length >= 6 ? Integer.parseInt(args[5]) : DEFAULT_THRESHOLD;
            }
        }
        if (impl.equals("sequential")) {
            threadCount = 1;
        }

        try {
            Schedule schedule = Schedule.open(schedulePath);

            ScheduleIndex index = ScheduleIndex.build(schedule);
            List<Query> queries = QueryReader.read(queriesPath);

            List<String> lines = new ArrayList<>();
            for (Query query : queries) {
                long start = System.nanoTime();
                SearchResult result = solve(index, query, impl, threadCount, threshold);
                long ms = (System.nanoTime() - start) / 1_000_000;
                lines.addAll(result.toLines(query, ms));
            }

            Files.write(resultPath, lines);
        } catch (IOException ex) {
            System.err.println("Ошибка ввода-вывода: " + ex.getMessage());
        }
    }

    /** Поиск маршрутов по одному запросу выбранной реализацией. */
    private static SearchResult solve(ScheduleIndex index, Query query, String impl, int threadCount, int threshold) {
        switch (impl) {
            case "parallel1":
                return new RouteSolverParallel(index, query, threadCount).solve();
            case "parallel2":
                return new RouteSolverForkJoin(index, query, threadCount, threshold).solve();
            case "parallel3":
                return new RouteSolverFine(index, query, threadCount, threshold).solve();
            default:
                return new RouteSolver(index, query).solve();
        }
    }

    private static boolean isInteger(String s) {
        try {
            Integer.parseInt(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}

