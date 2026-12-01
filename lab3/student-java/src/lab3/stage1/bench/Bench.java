package lab3.stage1.bench;

import lab3.Schedule;
import lab3.stage1.Query;
import lab3.stage1.QueryReader;
import lab3.stage1.RouteSolver;
import lab3.stage1.ScheduleIndex;
import lab3.stage1.SearchResult;
import lab3.stage1.parallel1.RouteChunk;
import lab3.stage1.parallel1.RouteSolverParallel;
import lab3.stage1.parallel2.RouteSolverForkJoin;
import lab3.stage1.parallel3.RouteSolverFine;
import lab3.stage1.parallel4.RouteSolverSingle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Стенд замеров этапа 1.
 *
 * <p>Для каждого выбранного запроса и каждого числа потоков: сначала {@code warmup} прогревочных
 * прогонов (не учитываются), затем {@code runs} замеров времени. Пишет СЫРЫЕ прогоны в CSV
 * (медиану/ускорение считает bench/plot.py). Индекс строится один раз и в замер не входит.
 *
 * <p>Запуск (пример):
 * <pre>
 * java -cp out lab3.stage1.bench.Bench --schedule ../data/schedule.bin --queries ../data/queries.txt \
 *      --impl parallel1 --threads 1,2,4,8,12,24 --out bench/parallel1-handwork --id Q1,Q2,Q6,Q11 \
 *      --runs 5 --warmup 3
 * </pre>
 * Режим «работа по потокам» для одного запроса: добавить {@code --work}.
 */
public final class Bench {
    public static void main(String[] args) throws IOException {
        Map<String, String> a = parseArgs(args);

        Path schedulePath = Path.of(required(a, "schedule"));
        Path queriesPath = Path.of(required(a, "queries"));
        Path outDir = Path.of(required(a, "out"));
        String impl = a.getOrDefault("impl", "sequential");
        int runs = Integer.parseInt(a.getOrDefault("runs", "5"));
        int warmup = Integer.parseInt(a.getOrDefault("warmup", "3"));
        Set<String> wanted = new HashSet<>(Arrays.asList(a.getOrDefault("id", "Q1,Q2,Q6,Q11").split(",")));
        boolean workReport = a.containsKey("work");
        boolean thresholdSweep = a.containsKey("threshold-sweep");
        boolean verifyOnly = a.containsKey("verify");
        int threshold = Integer.parseInt(a.getOrDefault("threshold", "1"));

        List<Integer> threadValues = impl.equals("sequential")
                ? List.of(1)
                : parseThreads(a.getOrDefault("threads", "1,2,4,8,12,24"));

        Files.createDirectories(outDir);

        System.out.println("открываю расписание...");
        Schedule schedule = Schedule.open(schedulePath);
        System.out.println("строю индекс (один раз, в замер не входит)...");
        ScheduleIndex index = ScheduleIndex.build(schedule);
        List<Query> queries = QueryReader.read(queriesPath);

        List<Query> selected = new ArrayList<>();
        for (Query q : queries) {
            if (wanted.contains("Q" + q.id())) selected.add(q);
        }
        if (selected.isEmpty()) {
            System.err.println("не найдено ни одного из запросов: " + wanted);
            return;
        }

        if (workReport) {
            writeWorkReport(outDir, index, selected, impl, threadValues.get(threadValues.size() - 1), threshold);
            return;
        }
        if (thresholdSweep) {
            writeThresholdSweep(outDir, index, selected, impl, a, runs, warmup);
            return;
        }
        if (verifyOnly) {
            verify(index, selected, impl, threadValues, threshold);
            return;
        }
        if (a.containsKey("phases")) {
            phases(index, selected, threadValues, threshold);
            return;
        }

        System.out.printf("impl=%s, запросов=%d, потоки=%s, runs=%d, warmup=%d%n",
                impl, selected.size(), threadValues, runs, warmup);

        List<String> rows = new ArrayList<>();

        for (Query query : selected) {
            for (int threads : threadValues) {
                for (int i = 0; i < warmup; i++) {
                    timeOnce(index, query, impl, threads, threshold);
                }
                for (int i = 0; i < runs; i++) {
                    double ms = timeOnce(index, query, impl, threads, threshold);
                    rows.add(String.format(Locale.ROOT, "%s,Q%d,%d,%d,%.3f", impl, query.id(), threads, i, ms));
                }
                System.out.printf("  %s Q%d threads=%d - готово%n", impl, query.id(), threads);
            }
        }

        Path csv = outDir.resolve("runs.csv");
        List<String> all = new ArrayList<>();
        all.add("impl,query,threads,run,ms");
        if (a.containsKey("append") && Files.exists(csv)) {
            List<String> old = Files.readAllLines(csv);
            for (int i = 1; i < old.size(); i++) {
                if (!old.get(i).isBlank()) all.add(old.get(i));
            }
        }
        all.addAll(rows);
        Files.write(csv, all);
        System.out.println("записано: " + csv);
    }

    /** Один прогон solve() выбранной реализации. */
    private static SearchResult runOnce(ScheduleIndex index, Query query, String impl, int threads, int threshold) {
        if (impl.equals("sequential")) {
            return new RouteSolver(index, query).solve();
        }
        if (impl.equals("parallel2")) {
            return new RouteSolverForkJoin(index, query, threads, threshold).solve();
        }
        if (impl.equals("parallel3")) {
            return new RouteSolverFine(index, query, threads, threshold).solve();
        }
        if (impl.equals("parallel4")) {
            return new RouteSolverSingle(index, query, threads, threshold).solve();
        }
        return new RouteSolverParallel(index, query, threads).solve();
    }

    /** Один прогон solve() с замером времени (мс). */
    private static double timeOnce(ScheduleIndex index, Query query, String impl, int threads, int threshold) {
        long t0 = System.nanoTime();
        runOnce(index, query, impl, threads, threshold);
        return (System.nanoTime() - t0) / 1_000_000.0;
    }

    /** Сверка выбранной реализации с последовательной (count и top-10). */
    private static void verify(ScheduleIndex index, List<Query> selected, String impl, List<Integer> threadValues, int threshold) {
        int fails = 0;
        for (Query query : selected) {
            SearchResult base = new RouteSolver(index, query).solve();
            for (int threads : threadValues) {
                SearchResult got = runOnce(index, query, impl, threads, threshold);
                boolean ok = got.count() == base.count() && got.top().equals(base.top());
                System.out.printf("  Q%d threads=%d: %s%n", query.id(), threads, ok ? "OK" : "FAIL");
                if (!ok) fails++;
            }
        }
        System.out.println(fails == 0 ? "VERIFY: OK" : "VERIFY: FAIL (" + fails + ")");
    }

    /** Замер «работа по потокам» для всех выбранных запросов (parallel1 — по кускам, parallel3 — по потокам пула). */
    private static void writeWorkReport(Path outDir, ScheduleIndex index, List<Query> selected, String impl, int threads, int threshold) throws IOException {
        if (!impl.equals("parallel1") && !impl.equals("parallel3")) {
            System.err.println("--work поддерживается для parallel1 и parallel3");
            return;
        }
        for (Query query : selected) {
            List<String> rows = new ArrayList<>();
            rows.add("thread,work");

            if (impl.equals("parallel3")) {
                RouteSolverFine solver = new RouteSolverFine(index, query, threads, threshold);
                solver.solve();
                for (Map.Entry<Long, Long> e : solver.workByThread().entrySet()) {
                    rows.add(String.format(Locale.ROOT, "%d,%d", e.getKey(), e.getValue()));
                }
            } else {
                RouteSolverParallel solver = new RouteSolverParallel(index, query, threads);
                solver.solve();
                int i = 0;
                for (RouteChunk chunk : solver.chunks()) {
                    rows.add(String.format(Locale.ROOT, "%d,%d", i++, chunk.getWork()));
                }
            }

            Path csv = outDir.resolve("work_Q" + query.id() + ".csv");
            Files.write(csv, rows);
            System.out.println("записано: " + csv);
        }
    }

    /**
     * Диагностика фаз {@code parallel3}: сколько идёт фаза сборки пар и сколько — обработка
     * третьего плеча, плюс размер массива пар.
     */
    private static void phases(ScheduleIndex index, List<Query> selected, List<Integer> threadValues, int threshold) {
        int threads = threadValues.get(threadValues.size() - 1);
        for (Query query : selected) {
            for (int i = 0; i < 3; i++) {
                new RouteSolverFine(index, query, threads, threshold).solve();   // прогрев
            }
            RouteSolverFine solver = new RouteSolverFine(index, query, threads, threshold);
            solver.solve();
            System.out.printf("Q%d threads=%d: сборка пар=%.1f мс, третье плечо=%.1f мс, пар=%,d, сумма фаз=%.1f мс%n",
                    query.id(), threads, solver.buildMs(), solver.pairMs(), solver.pairCount(),
                    solver.buildMs() + solver.pairMs());
        }
    }

    private static List<Integer> parseThreads(String s) {
        List<Integer> list = new ArrayList<>();
        for (String part : s.split(",")) {
            list.add(Integer.parseInt(part.trim()));
        }
        return list;
    }

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            String key = args[i];
            if (!key.startsWith("--")) throw new IllegalArgumentException("неверный аргумент: " + key);
            key = key.substring(2);
            if (key.equals("work") || key.equals("append") || key.equals("threshold-sweep") || key.equals("verify") || key.equals("phases")) {   // флаги без значения
                map.put(key, "true");
                continue;
            }
            if (i + 1 >= args.length) throw new IllegalArgumentException("нет значения для --" + key);
            map.put(key, args[++i]);
        }
        return map;
    }

    private static String required(Map<String, String> a, String key) {
        String v = a.get(key);
        if (v == null) throw new IllegalArgumentException("нужен аргумент --" + key);
        return v;
    }

    /** Развёртка по порогу для выбранных запросов (обычно один тяжёлый) при заданном числе потоков. */
    private static void writeThresholdSweep(Path outDir, ScheduleIndex index, List<Query> selected, String impl,
                                            Map<String, String> a, int runs, int warmup) throws IOException {
        List<Integer> thresholds = parseThreads(a.getOrDefault("thresholds", "1,10,100,1000"));
        int threads = Integer.parseInt(a.getOrDefault("threads", "12"));
        for (Query query : selected) {
            List<String> rows = new ArrayList<>();
            rows.add("threshold,run,ms");
            for (int threshold : thresholds) {
                for (int i = 0; i < warmup; i++) {
                    timeOnce(index, query, impl, threads, threshold);
                }
                for (int i = 0; i < runs; i++) {
                    double ms = timeOnce(index, query, impl, threads, threshold);
                    rows.add(String.format(Locale.ROOT, "%d,%d,%.3f", threshold, i, ms));
                }
                System.out.printf("  %s Q%d threshold=%d — готово%n", impl, query.id(), threshold);
            }
            Path csv = outDir.resolve("threshold_Q" + query.id() + ".csv");
            Files.write(csv, rows);
            System.out.println("записано: " + csv);
        }
    }

    private Bench() {}
}
