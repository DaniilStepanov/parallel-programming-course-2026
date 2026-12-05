package lab3.stage1;

import lab3.Schedule;
import lab3.stage1.solver.ForkJoinSolver;
import lab3.stage1.solver.QuerySolver;
import lab3.stage1.solver.SequentialQuerySolver;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Stage 1 entry point: reads the schedule, builds the index once and solves every query in order. */
public final class Main {
    public static void main(String[] commandLineArguments) throws IOException {
        Args args = Args.parse(commandLineArguments);

        Schedule schedule = Schedule.open(args.schedulePath);
        Index index = new Index(schedule);

        try (BufferedReader queriesReader = Files.newBufferedReader(args.queriesPath)) {
            QuerySolver solver = createSolver(args, schedule, index);

            String line;
            int queryNumber = 1;
            while ((line = queriesReader.readLine()) != null) {
                Query query = Query.parseLine(line);
                query.resolveIds(schedule);

                long startNanos = System.nanoTime();
                QuerySolver.QueryResult result = solver.solve(query);
                long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;

                System.out.printf("Q%d %s %s %d count=%d ms=%d%n",
                        queryNumber, query.from(), query.to(), query.day(), result.count(), elapsedMs);
                for (QuerySolver.RouteRes route : result.top()) {
                    System.out.printf("  %d %d %s%n",
                            route.price(), route.time(), join(route.flightIds(), "-"));
                }
                queryNumber++;
            }
        }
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
            case "forkjoin", "fj" -> new ForkJoinSolver(schedule, index, args.threads, args.threshold);
            default -> throw new IllegalArgumentException(
                    String.format("unknown solver: %s (expected: sequential|seq|forkjoin|fj)", args.solver));
        };
    }

    static final class Args {
        public Path queriesPath = null;
        public Path schedulePath = null;
        public String solver = "sequential";
        public int threads = Runtime.getRuntime().availableProcessors();
        public int threshold = 64;

        public static Args parse(String[] commandLineArguments) {
            Args parsed = new Args();

            int i = 0;
            for (; i < commandLineArguments.length; i++) {
                if (commandLineArguments[i].equals("--queries")) {
                    parsed.queriesPath = Path.of(commandLineArguments[++i]);
                } else if (commandLineArguments[i].equals("--schedule")) {
                    parsed.schedulePath = Path.of(commandLineArguments[++i]);
                } else if (commandLineArguments[i].equals("--solver")) {
                    parsed.solver = commandLineArguments[++i];
                } else if (commandLineArguments[i].equals("--threads")) {
                    parsed.threads = parseInt(commandLineArguments[++i]);
                } else if (commandLineArguments[i].equals("--threshold")) {
                    parsed.threshold = parseInt(commandLineArguments[++i]);
                } else {
                    throw new IllegalArgumentException(
                            String.format("unknown argument: %s", commandLineArguments[i]));
                }
            }
            if (i < commandLineArguments.length) {
                throw new IllegalArgumentException(
                        String.format("unexpected args: %s",
                                Arrays.asList(commandLineArguments).subList(i, commandLineArguments.length)));
            }
            if (parsed.schedulePath == null) {
                throw new IllegalArgumentException("--schedule not specified");
            }
            if (parsed.queriesPath == null) {
                throw new IllegalArgumentException("--queries not specified");
            }
            if (parsed.threads < 1) {
                throw new IllegalArgumentException("threads must be >= 1, got " + parsed.threads);
            }
            if (parsed.threshold < 1) {
                throw new IllegalArgumentException("threshold must be >= 1, got " + parsed.threshold);
            }

            return parsed;
        }

        private static int parseInt(String value) {
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("invalid integer: " + value, e);
            }
        }
    }
}
