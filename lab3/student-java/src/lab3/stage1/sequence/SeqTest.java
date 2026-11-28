package lab3.stage1.sequence;

import lab3.Schedule;
import lab3.stage1.Stage1TestRunner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class SeqTest {

    private static final Path DEFAULT_OUTPUT_DIRECTORY = Path.of("lab3/data/seq");
    private static final String DEFAULT_OUTPUT_FILE = "seq-run.txt";
    private static final int DEFAULT_WARMUP_PASSES = 0;

    public static void main(String[] args) throws IOException {
        String mode = args.length == 0 ? "--all" : args[0];
        boolean checkOnly = mode.equals("--q1");
        int queryNumber = mode.matches("Q([1-9]|1[0-9]|20)") ? Integer.parseInt(mode.substring(1)) : 0;
        int maxArguments = checkOnly ? 1 : 4;
        if ((!mode.equals("--all") && !checkOnly && queryNumber == 0) || args.length > maxArguments) {
            throw new IllegalArgumentException(
                    "Usage: SeqTest [--q1 | (--all | Q1–Q20) [outputDirectory [outputFile [warmupPasses]]]]");
        }
        Path outputDirectory = args.length > 1 ? Path.of(args[1]) : DEFAULT_OUTPUT_DIRECTORY;
        String fileName = args.length > 2 ? args[2] : DEFAULT_OUTPUT_FILE;
        int warmupPasses = args.length > 3 ? Integer.parseInt(args[3]) : DEFAULT_WARMUP_PASSES;
        if (warmupPasses < 0) {
            throw new IllegalArgumentException("warmupPasses must be >= 0");
        }

        Path data = Path.of("lab3/data");
        Schedule schedule = Schedule.open(data.resolve("schedule.bin"));
        SeqSearch search = new SeqSearch(schedule);
        if (checkOnly) {
            checkQ1(search, data.resolve("expected-stage1.txt"));
        } else {
            Stage1TestRunner.runToFile(data.resolve("queries.txt"), search::search, warmupPasses,
                    outputDirectory, fileName, queryNumber);
        }
    }

    private static void checkQ1(SeqSearch search, Path reference) throws IOException {
        var result = search.search("DYX", "CDG", 1);
        if (result.count() != 225_302_318L) {
            throw new AssertionError("Ожидали 225302318 маршрутов, получили " + result.count());
        }

        List<String> expected = Files.readAllLines(reference)
                .subList(1, 11).stream().map(String::strip).toList();
        List<String> actual = result.topRoutes().stream().map(Stage1TestRunner::formatRoute).toList();
        if (!actual.equals(expected)) {
            throw new AssertionError("Топ-10 Q1 отличается. Ожидали " + expected + ", получили " + actual);
        }

        System.out.printf("OK: Q1, %d маршрутов, топ-10 совпал с эталоном%n", result.count());
    }
}
