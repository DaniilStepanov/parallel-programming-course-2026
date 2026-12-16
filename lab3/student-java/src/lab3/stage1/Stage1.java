package lab3.stage1;

import lab3.Schedule;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class Stage1 {
    private record Query(String name, String from, String to, int day) {}

    public static void main(String[] arguments) throws Exception {
        Map<String, String> options = parseOptions(arguments);
        Path data = Path.of(options.getOrDefault("--data", "../data"));
        String version = options.getOrDefault("--version", "forkjoin");
        int threads = intOption(options, "--threads", Runtime.getRuntime().availableProcessors(), 1);
        int threshold = intOption(options, "--threshold", 1024, 1);
        int warmupRuns = intOption(options, "--warmup", 0, 0);
        int measuredRuns = intOption(options, "--runs", 1, 1);
        boolean printStats = options.containsKey("--stats");
        Set<String> selectedQueries = options.containsKey("--only") ? Set.of(options.get("--only").split(",")) : null;

        long loadStart = System.nanoTime();
        Schedule schedule = Schedule.open(data.resolve("schedule.bin"));
        FlightIndex index = FlightIndex.build(schedule);
        List<Query> queries = loadQueries(data.resolve("queries.txt"));
        System.err.printf("version=%s threads=%d threshold=%d, index built in %d ms%n",
                version, threads, threshold, (System.nanoTime() - loadStart) / 1_000_000);

        try (RouteSearch search = createSearch(version, threads, threshold)) {
            for (Query query : queries) {
                if (selectedQueries != null && !selectedQueries.contains(query.name())) continue;
                int origin = schedule.airportId(query.from()), destination = schedule.airportId(query.to());
                if (origin < 0 || destination < 0) throw new IllegalArgumentException("unknown airport in " + query);
                long[] runNanos = new long[measuredRuns];
                RouteSearch.Result result = null;
                for (int run = 0; run < warmupRuns + measuredRuns; run++) {
                    long start = System.nanoTime();
                    result = search.search(new RouteFinder(index, origin, destination, query.day()));
                    long elapsed = System.nanoTime() - start;
                    if (run >= warmupRuns) runNanos[run - warmupRuns] = elapsed;
                }
                Arrays.sort(runNanos);
                System.out.printf(Locale.ROOT, "%s %s %s %d count=%d ms=%.1f%n", query.name(), query.from(), query.to(), query.day(),
                        result.routes().routeCount(), runNanos[measuredRuns / 2] / 1e6);
                for (String line : result.routes().topLines()) System.out.println("  " + line);
                if (printStats) System.err.println(query.name() + " routes per thread: " + result.routesPerThread()
                        + " tasks per thread: " + result.tasksPerThread());
            }
        }
    }

    private static RouteSearch createSearch(String version, int threads, int threshold) {
        return switch (version) {
            case "seq" -> new SequentialSearch();
            case "threads" -> new ThreadSplitSearch(threads);
            case "forkjoin" -> new ForkJoinSearch(threads, threshold);
            default -> throw new IllegalArgumentException("unknown version " + version + ", expected seq, threads or forkjoin");
        };
    }

    private static List<Query> loadQueries(Path file) throws Exception {
        List<String> lines = Files.readAllLines(file).stream().filter(line -> !line.isBlank()).toList();
        Query[] queries = new Query[lines.size()];
        for (int lineNumber = 0; lineNumber < lines.size(); lineNumber++) {
            String[] parts = lines.get(lineNumber).trim().split("\\s+");
            queries[lineNumber] = new Query("Q" + (lineNumber + 1), parts[0], parts[1], Integer.parseInt(parts[2]));
        }
        return List.of(queries);
    }

    private static Map<String, String> parseOptions(String[] arguments) {
        Map<String, String> options = new HashMap<>();
        for (int position = 0; position < arguments.length; position++) {
            String name = arguments[position];
            if (!name.startsWith("--")) throw new IllegalArgumentException("bad argument: " + name);
            boolean hasValue = position + 1 < arguments.length && !arguments[position + 1].startsWith("--");
            options.put(name, hasValue ? arguments[++position] : "");
        }
        return options;
    }

    private static int intOption(Map<String, String> options, String name, int fallback, int minimum) {
        int value = options.containsKey(name) ? Integer.parseInt(options.get(name)) : fallback;
        if (value < minimum) throw new IllegalArgumentException(name + " must be at least " + minimum + ", got " + value);
        return value;
    }
}
