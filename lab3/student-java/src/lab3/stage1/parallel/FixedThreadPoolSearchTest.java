package lab3.stage1.parallel;

import lab3.Schedule;
import lab3.stage1.Stage1TestRunner;

import java.io.IOException;
import java.nio.file.Path;

public class FixedThreadPoolSearchTest {

    private static final int DEFAULT_THREADS = 12;
    private static final int DEFAULT_CHUNK_SIZE = 32;
    private static final int DEFAULT_WARMUP_PASSES = 3;
    private static final String DEFAULT_OUTPUT_FILE = "pool-12t-32c-3w.txt";

    public static void main(String[] args) throws IOException {
        if (args.length > 5) {
            throw new IllegalArgumentException(
                    "Usage: FixedThreadPoolSearchTest [threads [chunkSize [warmupPasses [outputFile [queryNumber]]]]]");
        }

        int threads = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_THREADS;
        int chunkSize = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_CHUNK_SIZE;
        int warmupPasses = args.length > 2 ? Integer.parseInt(args[2]) : DEFAULT_WARMUP_PASSES;
        String fileName = args.length > 3 ? args[3] : DEFAULT_OUTPUT_FILE;
        int queryNumber = args.length > 4 ? Integer.parseInt(args[4]) : 0;

        if (threads <= 0 || chunkSize <= 0 || warmupPasses < 0) {
            throw new IllegalArgumentException("threads and chunkSize must be > 0; warmupPasses must be >= 0");
        }

        Path data = Path.of("lab3/data");
        Schedule schedule = Schedule.open(data.resolve("schedule.bin"));
        try (var search = new FixedThreadPoolSearch(schedule, threads, chunkSize)) {
            Stage1TestRunner.runToFile(data.resolve("queries.txt"), search::search, warmupPasses,
                    data.resolve("parallel").resolve("fixed"), fileName, queryNumber);
        }
    }
}
