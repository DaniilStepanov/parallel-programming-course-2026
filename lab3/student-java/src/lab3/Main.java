package lab3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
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
        var departures = initDepartures(schedule);

        SearchStrategy strategy = new SingleSearchStrategy(schedule, departures);
        for (int i = 0; i < queries.size(); i++) {
            Query query = queries.get(i);
            long start = System.nanoTime();
            SearchResult result = strategy.search(query);
            long milliseconds = (System.nanoTime() - start) / 1_000_000;

            System.out.printf("Q%d %s %s %d count=%d ms=%d%n",
                    i + 1, schedule.airportCode(query.from()), schedule.airportCode(query.to()),
                    query.day(), result.waysCount, milliseconds);
            for (WayResult way : result.top) {
                String flightIds = Arrays.stream(way.flightIds)
                        .mapToObj(Integer::toString)
                        .collect(Collectors.joining("-"));
                System.out.printf("  %d %d %s%n", way.price, way.duration, flightIds);
            }
        }
    }

    private static HashMap<Integer, HashMap<Integer, int[]>> initDepartures(Schedule schedule) {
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

    private static List<Query> initQueries(Path data, Schedule schedule) throws IOException {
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
