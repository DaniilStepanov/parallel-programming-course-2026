package lab3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;

/** Main seq|threads|forkjoin batchSize threads queryNumber */
public class Main {
    public static void main(String[] args) throws Exception {
        if (args.length != 4) {
            throw new IllegalArgumentException(
                    "Usage: Main <seq|threads|forkjoin> <batchSize> <threads> <queryNumber>");
        }

        String version = args[0];
        int batchSize = Integer.parseInt(args[1]);
        int threads = Integer.parseInt(args[2]);
        int queryNumber = Integer.parseInt(args[3]);
        if (!List.of("seq", "threads", "forkjoin").contains(version)) {
            throw new IllegalArgumentException("Unknown version: " + version);
        }
        if (batchSize < 1 || threads < 1 || queryNumber < 1) {
            throw new IllegalArgumentException("Batch size, threads and query number must be positive");
        }

        Path data = Files.isDirectory(Path.of("data")) ? Path.of("data") : Path.of("lab3/data");
        var queries = Files.readAllLines(data.resolve("queries.txt")).stream()
                .filter(line -> !line.isBlank()).toList();
        if (queryNumber > queries.size()) {
            throw new IllegalArgumentException("Query number must be between 1 and " + queries.size());
        }
        String[] query = queries.get(queryNumber - 1).trim().split("\\s+");
        if (query.length != 3) {
            throw new IllegalArgumentException("Expected FROM TO DAY in Q" + queryNumber);
        }

        Schedule schedule = Schedule.open(data.resolve("schedule.bin"));
        int from = schedule.airportId(query[0]);
        int to = schedule.airportId(query[1]);
        int day = Integer.parseInt(query[2]);
        if (from < 0 || to < 0 || day < 0 || day > 6) {
            throw new IllegalArgumentException("Invalid airports or day in Q" + queryNumber);
        }
        FlightIndexByDep index = new FlightIndexByDep(schedule);
        index.createIndex();
        SeqSearch sequential = new SeqSearch(schedule, index);
        String header = "Q" + queryNumber + " " + query[0] + " " + query[1] + " " + day;

        switch (version) {
            case "seq" -> runSearch(header, () -> sequential.search(from, to, day));
            case "threads" -> {
                int size = sequential.firstFlights(from, day).size();
                int tasks = Math.max(1, (int) ((size + (long) batchSize - 1) / batchSize));
                try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
                    ThreadSearch search = new ThreadSearch(sequential, pool, tasks);
                    runSearch(header, () -> search.search(from, to, day));
                }
            }
            case "forkjoin" -> {
                try (ForkJoinPool pool = new ForkJoinPool(threads)) {
                    ForkJoinSearch search = new ForkJoinSearch(sequential, pool, batchSize);
                    runSearch(header, () -> search.search(from, to, day));
                }
            }
        }
    }

    private static void runSearch(String header, Callable<SeqSearch.Result> search) throws Exception {
        for (int i = 0; i < 2; i++) {
            search.call();
        }

        long[] times = new long[5];
        SeqSearch.Result result = null;
        for (int i = 0; i < times.length; i++) {
            long started = System.nanoTime();
            result = search.call();
            times[i] = System.nanoTime() - started;
        }
        Arrays.sort(times);
        double ms = times[times.length / 2] / 1_000_000.0;

        System.out.printf(Locale.ROOT, "%s count=%d ms=%.3f%n", header, result.count(), ms);
        for (SeqSearch.Route route : result.top()) {
            StringJoiner ids = new StringJoiner("-");
            for (int id : route.flightIds()) {
                ids.add(Integer.toString(id));
            }
            System.out.printf("  %d %d %s%n", route.price(), route.duration(), ids);
        }
    }
}
