package lab3.stage1;

import lab3.Schedule;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Этап 1: последовательный поиск 10 самых дешёвых маршрутов по расписанию.
 *
 * <p>Запуск: java -cp out lab3.stage1.Stage1 &lt;schedule.bin&gt; &lt;queries.txt&gt; &lt;output.txt&gt;
 */
public final class Stage1 {
    public static void main(String[] args) {
        if (args.length < 3) {
            System.err.println("Использование: java lab3.stage1.Stage1 <schedule.bin> <queries.txt> <output.txt>");
            return;
        }
        Path schedulePath = Path.of(args[0]);
        Path queriesPath = Path.of(args[1]);
        Path resultPath = Path.of(args[2]);

        try {
            Schedule schedule = Schedule.open(schedulePath);

            ScheduleIndex index = ScheduleIndex.build(schedule);
            List<Query> queries = QueryReader.read(queriesPath);

            List<String> lines = new ArrayList<>();
            for (Query query : queries) {
                long start = System.nanoTime();
                SearchResult result = solve(index, query);
                long ms = (System.nanoTime() - start) / 1_000_000;
                lines.addAll(result.toLines(query, ms));
            }

            Files.write(resultPath, lines);
        } catch (IOException ex) {
            System.err.println("Ошибка ввода-вывода: " + ex.getMessage());
        }
    }

    /** Поиск маршрутов по одному запросу. */
    private static SearchResult solve(ScheduleIndex index, Query query) {
        return new RouteSolver(index, query).solve();
    }
}

