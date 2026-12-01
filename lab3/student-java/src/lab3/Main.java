package lab3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import lab3.search.Query;
import lab3.search.SearchResult;
import lab3.search.SearchStrategy;
import lab3.search.SingleSearchStrategy;
import lab3.search.WayResult;

public class Main {

    public static void main(String[] args) throws Exception {
        Path data = Path.of(args.length == 0 ? "../data" : args[0]);
        Schedule schedule = Schedule.open(data.resolve("schedule.bin"));

        List<Query> queries = initQueries(data, schedule);
        HashMap<Integer, List<Integer>> departures = initDepartures(schedule);

        for (List<Integer> flights : departures.values()) {
            flights.sort(Comparator.comparingInt(schedule::dep));
        }

        SearchStrategy strategy = new SingleSearchStrategy(schedule, departures);
        for (int i = 0; i < queries.size(); i++) {
            Query query = queries.get(i);
            long start = System.nanoTime();
            SearchResult result = strategy.search(query);
            long milliseconds = (System.nanoTime() - start) / 1_000_000;
        }
    }

    private static HashMap<Integer, List<Integer>> initDepartures(Schedule schedule) {
        HashMap<Integer, List<Integer>> departures = new HashMap<>();
        for (int i = 0 ; i < schedule.nFlights; i++) {
            var current = departures.computeIfAbsent(schedule.from(i), key -> new ArrayList<>());
            current.add(i);
            departures.put(schedule.from(i), current);
        }
        return departures;
    }

    private static List<Query> initQueries(Path data, Schedule schedule) throws IOException {
        List<Query> queries = new ArrayList<>();
        for (String line : Files.readAllLines(data.resolve("queries.txt"))) {
            String[] parts = line.split(" ");

            int from = schedule.airportId(parts[0]);
            int to = schedule.airportId(parts[1]);
            int day = Integer.parseInt(parts[2]);

            queries.add(new Query(from, to, day));
        }
        return queries;
    }
}
