package lab3.stage1;

import lab3.Schedule;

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
            QuerySolver solver = new SequentialQuerySolver(schedule, index);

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

    static final class Args {
        public Path queriesPath = null;
        public Path schedulePath = null;

        public static Args parse(String[] commandLineArguments) {
            Args parsed = new Args();

            int i = 0;
            for (; i < commandLineArguments.length; i++) {
                if (commandLineArguments[i].equals("--queries")) {
                    parsed.queriesPath = Path.of(commandLineArguments[++i]);
                } else if (commandLineArguments[i].equals("--schedule")) {
                    parsed.schedulePath = Path.of(commandLineArguments[++i]);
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

            return parsed;
        }
    }
}
