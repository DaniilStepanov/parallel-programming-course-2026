package lab3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import lab3.search.*;

public class Main {
    static final int WARMUP = 5;
    static final int REPEATS = 7;
    static final int DEFAULT_THRESHOLD = 16;

    public static void main(String[] args) throws Exception {
        Path data = Path.of("../data");
        Schedule schedule = Schedule.open(data.resolve("schedule.bin"));

        List<Query> queries = initQueries(data, schedule);
        var departures = initDepartures(schedule);

        Path results = Path.of("results");
        Files.createDirectories(results);
        int threads = Runtime.getRuntime().availableProcessors();
        int threshold = DEFAULT_THRESHOLD;
        for (int i = 0; i < args.length; i += 2) {
            switch (args[i]) {
                case "--threads" -> threads = Integer.parseInt(args[i + 1]);
                case "--threshold" -> threshold = Integer.parseInt(args[i + 1]);
                default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
            }
        }
        var strategies = new LinkedHashMap<String, SearchStrategy>();
        strategies.put("single", new SingleSearchStrategy(schedule, departures));
        strategies.put("pool", new PoolSearchStrategy(schedule, departures, threads));
        strategies.put("forkjoin", new ForkJoinStrategy(schedule, departures, threads, threshold));

        for (var entry : strategies.entrySet()) {
            Path file = results.resolve(entry.getKey() + ".txt");
            try (SearchStrategy strategy = entry.getValue();
                 var output = Files.newBufferedWriter(file)) {
                for (int i = 0; i < queries.size(); i++) {
                    Query query = queries.get(i);
                    for (int pass = 0; pass < WARMUP; pass++) {
                        strategy.search(query);
                    }
                    long[] elapsed = new long[REPEATS];
                    SearchResult result = null;
                    for (int pass = 0; pass < REPEATS; pass++) {
                        long start = System.nanoTime();
                        result = strategy.search(query);
                        elapsed[pass] = System.nanoTime() - start;
                    }
                    Arrays.sort(elapsed);
                    output.write(formatResult(i + 1, query, result, elapsed[REPEATS / 2] / 1_000_000, schedule));
                }
            }
            System.out.println(file.toAbsolutePath());
        }
    }

    static String formatResult(int number, Query query, SearchResult result, long milliseconds, Schedule schedule) {
        var output = new StringBuilder(String.format("Q%d %s %s %d count=%d ms=%d%n",
                number, schedule.airportCode(query.from()), schedule.airportCode(query.to()),
                query.day(), result.waysCount, milliseconds));
        for (WayResult way : result.top) {
            String flightIds = Arrays.stream(way.flightIds)
                    .mapToObj(Integer::toString)
                    .collect(Collectors.joining("-"));
            output.append(String.format("  %d %d %s%n", way.price, way.duration, flightIds));
        }
        return output.toString();
    }

    static HashMap<Integer, HashMap<Integer, int[]>> initDepartures(Schedule schedule) {
        var grouped = new HashMap<Integer, HashMap<Integer, ArrayList<Integer>>>();
        for (int id = 0; id < schedule.nFlights; id++) {
            grouped.computeIfAbsent(schedule.from(id), key -> new HashMap<>())
                    .computeIfAbsent(schedule.to(id), key -> new ArrayList<>())
                    .add(id);
        }

        var departures = new HashMap<Integer, HashMap<Integer, int[]>>();
        var order = Comparator.comparingInt(schedule::dep);
        for (var origin : grouped.entrySet()) {
            var destinations = new HashMap<Integer, int[]>();
            for (var destination : origin.getValue().entrySet()) {
                var flights = destination.getValue();
                flights.sort(order);
                destinations.put(destination.getKey(), flights.stream().mapToInt(Integer::intValue).toArray());
            }
            departures.put(origin.getKey(), destinations);
        }
        return departures;
    }

    static List<Query> initQueries(Path data, Schedule schedule) throws IOException {
        List<Query> queries = new ArrayList<>();
        for (String line : Files.readAllLines(data.resolve("queries.txt"))) {
            String[] parts = line.split(" ");
            queries.add(new Query(
                    schedule.airportId(parts[0]),
                    schedule.airportId(parts[1]),
                    Integer.parseInt(parts[2])));
        }
        return queries;
    }
}
