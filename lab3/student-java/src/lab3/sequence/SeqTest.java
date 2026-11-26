package lab3.sequence;

import lab3.Schedule;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

public class SeqTest {

    public static void main(String[] args) throws IOException {
        String mode = args.length == 0 ? "--all" : args[0];
        if (args.length > 1 || (!mode.equals("--all") && !mode.equals("--q1"))) {
            throw new IllegalArgumentException("Usage: SeqTest [--all | --q1]");
        }

        Path data = Path.of("lab3/data");
        Schedule schedule = Schedule.open(data.resolve("schedule.bin"));
        SeqSearch search = new SeqSearch(schedule);
        if (mode.equals("--q1")) {
            checkQ1(search, data.resolve("expected-stage1.txt"));
        } else {
            runAll(search, data.resolve("queries.txt"));
        }
    }

    private static void runAll(SeqSearch search, Path queries) throws IOException {
        int queryNumber = 0;
        for (String line : Files.readAllLines(queries)) {
            if (line.isBlank()) {
                continue;
            }
            String[] parts = line.strip().split("\\s+");
            String from = parts[0];
            String to = parts[1];
            int day = Integer.parseInt(parts[2]);

            long start = System.nanoTime();
            var result = search.search(from, to, day);
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
            System.out.printf("Q%d %s %s %d count=%d ms=%d%n", ++queryNumber, from, to, day, result.count(), elapsedMillis);
            for (var route : result.topRoutes()) {
                System.out.println("  " + formatRoute(route));
            }
        }
    }

    private static void checkQ1(SeqSearch search, Path reference) throws IOException {
        var result = search.search("DYX", "CDG", 1);
        if (result.count() != 225_302_318L) {
            throw new AssertionError("Ожидали 225302318 маршрутов, получили " + result.count());
        }

        List<String> expected = Files.readAllLines(reference)
                .subList(1, 11).stream().map(String::strip).toList();
        List<String> actual = result.topRoutes().stream().map(SeqTest::formatRoute).toList();
        if (!actual.equals(expected)) {
            throw new AssertionError("Топ-10 Q1 отличается. Ожидали " + expected + ", получили " + actual);
        }

        System.out.printf("OK: Q1, %d маршрутов, топ-10 совпал с эталоном%n", result.count());
    }

    private static String formatRoute(SeqSearch.Route route) {
        String flightIds = route.flightIds().stream().map(Object::toString).collect(Collectors.joining("-"));
        return "%d %d %s".formatted(route.price(), route.duration(), flightIds);
    }
}
