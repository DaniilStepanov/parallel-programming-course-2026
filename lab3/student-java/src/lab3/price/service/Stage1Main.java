package lab3.price.service;

import lab3.Schedule;
import lab3.price.service.search.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class Stage1Main {
    private final Schedule schedule;
    private final FlightIndex index;
    private final List<String> queries;
    private static final int P = Runtime.getRuntime().availableProcessors();

    private Stage1Main() throws Exception {
        schedule = Schedule.open(Path.of("data/schedule.bin"));
        index = new FlightIndex(schedule);
        queries = Files.readAllLines(Path.of("data/queries.txt"));
    }

    private ConsistentSearchEngine engine(String mode, int threads, int chunk) {
        return switch (mode) {
            case "seq" -> new ConsistentSearchEngine(schedule, index);
            case "pool" -> new ThreadPoolSearchEngineService(schedule, index, threads, chunk);
            case "stream" -> new ParallelStreamSearchEngineService(schedule, index, threads, chunk);
            default -> throw new IllegalArgumentException("Expected seq, pool, stream or bench");
        };
    }

    private void measure(String mode, int threads, int chunk, boolean bench, int... ids) {
        try (var search = engine(mode, threads, chunk)) {
            for (int id : ids) {
                String query = queries.get(id - 1).trim();
                String[] args = query.split("\\s+");
                int day = Integer.parseInt(args[2]);
                boolean profile = bench && id == 1 && threads == P && chunk <= 4 && !mode.equals("seq");
                Map<Long, Long> work = new ConcurrentHashMap<>();
                for (int run = 0; run <= (bench ? (profile ? 6 : 5) : 0); run++) {
                    if (run == 6) search.recordWork(n -> work.merge(Thread.currentThread().threadId(), n, Long::sum));
                    long start = System.nanoTime();
                    var result = search.findRelevantedTrips(args[0], args[1], day);
                    long ns = System.nanoTime() - start;
                    if (!bench) {
                        System.out.printf("Q%d %s count=%d ms=%d%n", id, query, result.count(), ns / 1_000_000);
                        result.topTrips().forEach(t -> System.out.println("  " + t));
                    } else if (run == 6) {
                        search.recordWork(null);
                        work.forEach((tid, count) -> System.out.printf("work,%s,%d,%d,%d,%d,%d%n",
                                mode, id, threads, chunk, tid, count));
                    } else if (run > 0) {
                        System.out.printf("time,%s,%d,%d,%d,%d,%d%n", mode, id, threads, chunk, run, ns);
                    }
                }
            }
        }
    }

    private void benchmark() {
        System.out.println("kind,mode,query,threads,chunk,run_or_tid,ns_or_routes");
        int[] ids = {1, 2, 6, 11};
        measure("seq", 1, 4, true, ids);
        List<Integer> sizes = new ArrayList<>();
        for (int n = 1; n < P; n *= 2) sizes.add(n);
        sizes.add(P);
        sizes.add(2 * P);
        for (int threads : sizes)
            for (String mode : List.of("pool", "stream"))
                measure(mode, threads, 4, true, ids);
        thresholds();
    }

    private void thresholds() {
        for (int chunk : new int[]{1, 2, 8, 16, 32})
            for (String mode : List.of("pool", "stream"))
                measure(mode, P, chunk, true, 1);
    }

    public static void main(String[] args) throws Exception {
        System.err.println("P=" + P);
        var app = new Stage1Main();
        if (args.length > 0 && args[0].equals("thresholds")) {
            app.thresholds();
        } else if (args.length > 0 && args[0].equals("bench")) {
            app.benchmark();
        } else {
            app.measure(args.length > 0 ? args[0] : "seq",
                    args.length > 1 ? Integer.parseInt(args[1]) : P,
                    args.length > 2 ? Integer.parseInt(args[2]) : 4,
                    false, java.util.stream.IntStream.rangeClosed(1, app.queries.size()).toArray());
        }
    }
}
