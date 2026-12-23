package lab3.stage1;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class ThreadSplitSearch implements RouteSearch {
    private final int threadCount;

    ThreadSplitSearch(int threadCount) {
        this.threadCount = threadCount;
    }

    @Override public Result search(RouteFinder finder) throws InterruptedException {
        int firstCount = finder.firstEnd - finder.firstStart;
        RouteCollector[] parts = new RouteCollector[threadCount];
        Thread[] threads = new Thread[threadCount];
        for (int part = 0; part < threadCount; part++) {
            int from = finder.firstStart + (int) ((long) firstCount * part / threadCount);
            int to = finder.firstStart + (int) ((long) firstCount * (part + 1) / threadCount);
            RouteCollector routes = new RouteCollector();
            parts[part] = routes;
            threads[part] = new Thread(() -> finder.searchFirstFlights(from, to, routes));
            threads[part].start();
        }
        RouteCollector total = new RouteCollector();
        List<Long> routesPerThread = new ArrayList<>(threadCount);
        for (int part = 0; part < threadCount; part++) {
            threads[part].join();
            total.merge(parts[part]);
            routesPerThread.add(parts[part].routeCount());
        }
        return new Result(total, routesPerThread, Collections.nCopies(threadCount, 1L));
    }
}
