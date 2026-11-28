package lab3.stage1;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public final class Stage1TestRunner {

    private Stage1TestRunner() {
    }

    public static void runToFile(Path queriesFile, Search search, int warmupPasses,
                                 Path outputDirectory, String fileName) throws IOException {
        runToFile(queriesFile, search, warmupPasses, outputDirectory, fileName, 0);
    }

    public static void runToFile(Path queriesFile, Search search, int warmupPasses,
                                 Path outputDirectory, String fileName, int queryNumber) throws IOException {
        Path name = Path.of(fileName);
        if (fileName.isBlank() || name.isAbsolute() || name.getParent() != null
                || name.toString().equals(".") || name.toString().equals("..")) {
            throw new IllegalArgumentException("outputFile must be a file name inside " + outputDirectory);
        }

        Path directory = Files.createDirectories(outputDirectory);
        Path outputFile = directory.resolve(name);
        if (Files.exists(outputFile)) {
            throw new FileAlreadyExistsException(outputFile.toString());
        }

        List<Query> queries = readQueries(queriesFile);
        if (queryNumber < 0 || queryNumber > queries.size()) {
            throw new IllegalArgumentException("Нет запроса Q" + queryNumber);
        }
        if (queryNumber > 0) {
            queries = List.of(queries.get(queryNumber - 1));
        }

        Path temporaryFile = Files.createTempFile(directory, "stage1-", ".tmp");
        try {
            try (var output = Files.newBufferedWriter(temporaryFile)) {
                runQueries(queries, search, warmupPasses, output);
            }
            Files.move(temporaryFile, outputFile);
        } finally {
            Files.deleteIfExists(temporaryFile);
        }

        Files.copy(outputFile, System.out);
        System.err.println("Результаты сохранены в " + outputFile.toAbsolutePath());
    }

    private static List<Query> readQueries(Path queriesFile) throws IOException {
        List<Query> queries = new ArrayList<>();
        for (String line : Files.readAllLines(queriesFile)) {
            if (!line.isBlank()) {
                String[] parts = line.strip().split("\\s+");
                queries.add(new Query(queries.size() + 1, parts[0], parts[1], Integer.parseInt(parts[2])));
            }
        }
        return queries;
    }

    private static void runQueries(List<Query> queries, Search search, int warmupPasses, Appendable output) throws IOException {
        for (int pass = 0; pass < warmupPasses; pass++) {
            for (Query query : queries) {
                search.run(query.from(), query.to(), query.day());
            }
        }

        for (Query query : queries) {
            long start = System.nanoTime();
            SearchResult result = search.run(query.from(), query.to(), query.day());
            long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
            output.append("Q%d %s %s %d count=%d ms=%d%n".formatted(
                    query.number(), query.from(), query.to(), query.day(), result.count(), elapsedMillis));
            for (Route route : result.topRoutes()) {
                output.append("  ").append(formatRoute(route)).append(System.lineSeparator());
            }
        }
    }

    public static String formatRoute(Route route) {
        String flightIds = route.flightIds().stream().map(Object::toString).collect(Collectors.joining("-"));
        return "%d %d %s".formatted(route.price(), route.duration(), flightIds);
    }

    @FunctionalInterface
    public interface Search {
        SearchResult run(String from, String to, int day);
    }

    private record Query(int number, String from, String to, int day) {
    }
}
