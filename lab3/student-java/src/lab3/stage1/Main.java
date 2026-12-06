package lab3.stage1;

import lab3.Schedule;
import lab3.stage1.solver.ForkJoinSolver;
import lab3.stage1.solver.QuerySolver;
import lab3.stage1.solver.SequentialQuerySolver;
import lab3.stage1.solver.StreamSolver;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Stage 1 entry point: reads the schedule, builds the index once and solves every query in order.
 *
 * <p>Supports a benchmarking mode. When {@code --warmup} or {@code --runs} differs from the defaults
 * (warmup=0, runs=1), instead of printing per-query results it emits one CSV row per measured run with the
 * timing, the result count and, for every {@link QuerySolver}, the work attributed to each worker. That CSV is
 * the input for the plotting script ({@code tools/plot_results.py}).
 */
public final class Main {
    public static void main(String[] commandLineArguments) throws IOException {
        Args args = Args.parse(commandLineArguments);

        Schedule schedule = Schedule.open(args.schedulePath);
        Index index = new Index(schedule);
        QuerySolver solver = Main.createSolver(args, schedule, index);

        List<Query> queries = new ArrayList<>();
        try (BufferedReader queriesReader = Files.newBufferedReader(args.queriesPath)) {
            String line;
            while ((line = queriesReader.readLine()) != null) {
                Query query = Query.parseLine(line);
                query.resolveIds(schedule);
                queries.add(query);
            }
        }

        boolean measure = args.warmup != 0 || args.runs != 1;
        if (measure) {
            Main.runMeasurements(args, solver, queries);
        } else {
            Main.runSingle(args, solver, queries);
        }

        if (solver instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static void runSingle(Args args, QuerySolver solver, List<Query> queries) {
        int queryNumber = 1;
        for (Query query : queries) {
            long startNanos = System.nanoTime();
            QuerySolver.QueryResult result = solver.solve(query);
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;

            System.out.printf(
                    "Q%d %s %s %d count=%d ms=%d%n",
                    queryNumber,
                    query.from(),
                    query.to(),
                    query.day(),
                    result.count(),
                    elapsedMs
            );
            for (QuerySolver.RouteRes route : result.top()) {
                System.out.printf(
                        "  %d %d %s%n",
                        route.price(),
                        route.time(),
                        Main.join(route.flightIds(), "-")
                );
            }
            queryNumber++;
        }
    }

    private static void runMeasurements(Args args, QuerySolver solver, List<Query> queries) {
        System.out.println("query,from,to,day,solver,threads,threshold,run,ms,count,thread_work");
        int queryNumber = 1;
        for (Query query : queries) {
            for (int r = 0; r < args.warmup; r++) {
                solver.solve(query);
            }
            for (int run = 1; run <= args.runs; run++) {
                long startNanos = System.nanoTime();
                QuerySolver.QueryResult result = solver.solve(query);
                long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
                System.out.printf(
                        "%d,%s,%s,%d,%s,%d,%d,%d,%d,%d,%s%n",
                        queryNumber,
                        query.from(),
                        query.to(),
                        query.day(),
                        args.solver,
                        args.threads,
                        args.threshold,
                        run,
                        elapsedMs,
                        result.count(),
                        Main.threadWorkCsv(solver)
                );
            }
            queryNumber++;
        }
    }

    private static String threadWorkCsv(QuerySolver solver) {
        StringBuilder builder = new StringBuilder();
        long[] work = solver.lastThreadWork().clone();
        for (int i = 0; i < work.length; i++) {
            if (work[i] != 0L) {
                if (builder.length() > 0) {
                    builder.append(';');
                }
                builder.append(i).append('=').append(work[i]);
            }
        }
        if (builder.length() == 0) {
            builder.append("0=").append(solver.lastTotalWork());
        }
        return "\"" + builder + "\"";
    }

    private static String join(int[] values, String separator) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                builder.append(separator);
            }
            builder.append(values[i]);
        }
        return builder.toString();
    }

    private static QuerySolver createSolver(Args args, Schedule schedule, Index index) {
        return switch (args.solver) {
            case "sequential", "seq" -> new SequentialQuerySolver(schedule, index);
            case "forkjoin", "fj" -> new ForkJoinSolver(
                    schedule,
                    index,
                    args.threads,
                    args.threshold
            );
            case "stream" -> new StreamSolver(schedule, index, args.threads);
            default -> {
                assert false : "unknown solver " + args.solver
                        + " (expected: sequential|seq|forkjoin|fj|stream)";
                throw new AssertionError("unknown solver " + args.solver);
            }
        };
    }

    static final class Args {
        public Path queriesPath = null;
        public Path schedulePath = null;
        public String solver = "sequential";
        public int threads = Runtime.getRuntime().availableProcessors();
        public int threshold = 4096;
        public int warmup = 0;
        public int runs = 1;

        public static Args parse(String[] commandLineArguments) {
            Args parsed = new Args();

            for (int i = 0; i < commandLineArguments.length; i++) {
                switch (commandLineArguments[i]) {
                    case "--queries" -> parsed.queriesPath = Path.of(commandLineArguments[++i]);
                    case "--schedule" -> parsed.schedulePath = Path.of(commandLineArguments[++i]);
                    case "--solver" -> parsed.solver = commandLineArguments[++i];
                    case "--threads" -> parsed.threads = Args.parseInt(commandLineArguments[++i]);
                    case "--threshold" -> parsed.threshold = Args.parseInt(commandLineArguments[++i]);
                    case "--warmup" -> parsed.warmup = Args.parseInt(commandLineArguments[++i]);
                    case "--runs" -> parsed.runs = Args.parseInt(commandLineArguments[++i]);
                    default -> {
                        assert false : "unknown argument: " + commandLineArguments[i];
                        throw new AssertionError("unknown argument: " + commandLineArguments[i]);
                    }
                }
            }

            assert parsed.schedulePath != null : "--schedule not specified";
            assert parsed.queriesPath != null : "--queries not specified";
            assert parsed.threads >= 1 : "threads must be >= 1, got " + parsed.threads;
            assert parsed.threshold >= 1 : "threshold must be >= 1, got " + parsed.threshold;
            assert parsed.warmup >= 0 : "warmup must be >= 0, got " + parsed.warmup;
            assert parsed.runs >= 1 : "runs must be >= 1, got " + parsed.runs;

            return parsed;
        }

        private static int parseInt(String value) {
            boolean numeric = value.matches("-?\\d+");
            assert numeric : "invalid integer: " + value;
            return numeric ? Integer.parseInt(value) : 0;
        }
    }
}