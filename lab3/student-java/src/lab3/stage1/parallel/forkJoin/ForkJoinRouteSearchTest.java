package lab3.stage1.parallel.forkJoin;

import lab3.Schedule;
import lab3.stage1.Stage1TestRunner;

import java.io.IOException;
import java.nio.file.Path;

public class ForkJoinRouteSearchTest {

    private static final int DEFAULT_PARALLELISM = Runtime.getRuntime().availableProcessors();
    private static final int DEFAULT_THRESHOLD = 1;
    private static final int DEFAULT_WARMUP_PASSES = 1;
    private static final String DEFAULT_OUTPUT_FILE = "forkjoin-run.txt";

    public static void main(String[] args) throws IOException {
        if (args.length > 5) {
            throw new IllegalArgumentException(
                    "Usage: ForkJoinRouteSearchTest [parallelism [threshold [warmupPasses [outputFile [queryNumber]]]]]");
        }

        int parallelism = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PARALLELISM;
        int threshold = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_THRESHOLD;
        int warmupPasses = args.length > 2 ? Integer.parseInt(args[2]) : DEFAULT_WARMUP_PASSES;
        String fileName = args.length > 3 ? args[3] : DEFAULT_OUTPUT_FILE;
        int queryNumber = args.length > 4 ? Integer.parseInt(args[4]) : 0;
        if (parallelism <= 0 || threshold <= 0 || warmupPasses < 0) {
            throw new IllegalArgumentException("parallelism and threshold must be > 0; warmupPasses must be >= 0");
        }

        Path data = Path.of("lab3/data");
        Schedule schedule = Schedule.open(data.resolve("schedule.bin"));
        try (var search = new ForkJoinRouteSearch(schedule, parallelism, threshold)) {
            Stage1TestRunner.runToFile(data.resolve("queries.txt"), search, warmupPasses,
                    data.resolve("parallel").resolve("forkJoin"), fileName, queryNumber);
        }
    }
}
