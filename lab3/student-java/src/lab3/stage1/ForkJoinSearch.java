package lab3.stage1;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

final class ForkJoinSearch implements RouteSearch {
    private final ForkJoinPool pool;
    private final int threshold;

    ForkJoinSearch(int threadCount, int threshold) {
        pool = new ForkJoinPool(threadCount);
        this.threshold = threshold;
    }

    @Override public Result search(RouteFinder finder) {
        PairSpace pairs = new PairSpace(finder);
        RouteCollector routes = pool.invoke(pairs.new PairTask(0, pairs.pairCount()));
        finder.addDirectRoutes(finder.firstStart, finder.firstEnd, routes);
        List<Long> routesPerThread = new ArrayList<>();
        List<Long> tasksPerThread = new ArrayList<>();
        for (long[] counter : pairs.threadCounters) {
            routesPerThread.add(counter[0]);
            tasksPerThread.add(counter[1]);
        }
        return new Result(routes, routesPerThread, tasksPerThread);
    }

    @Override public void close() {
        pool.close();
    }

    private final class PairSpace {
        private final RouteFinder finder;
        private final int[] connectionStart;
        private final int[] pairOffset;
        private final Queue<long[]> threadCounters = new ConcurrentLinkedQueue<>();
        private final ThreadLocal<long[]> threadCounter = ThreadLocal.withInitial(() -> {
            long[] counter = new long[2];
            threadCounters.add(counter);
            return counter;
        });

        PairSpace(RouteFinder finder) {
            this.finder = finder;
            int firstCount = finder.firstEnd - finder.firstStart;
            connectionStart = new int[firstCount];
            pairOffset = new int[firstCount + 1];
            for (int firstIndex = 0; firstIndex < firstCount; firstIndex++) {
                int first = finder.firstStart + firstIndex;
                connectionStart[firstIndex] = finder.connectionStart(first);
                pairOffset[firstIndex + 1] = pairOffset[firstIndex] + finder.connectionEnd(first) - connectionStart[firstIndex];
            }
        }

        int pairCount() {
            return pairOffset[pairOffset.length - 1];
        }

        RouteCollector searchPairs(int start, int end) {
            RouteCollector routes = new RouteCollector();
            int firstIndex = lastFirstStartingAtOrBefore(start);
            for (int position = start; position < end; firstIndex++) {
                int pairEnd = Math.min(end, pairOffset[firstIndex + 1]);
                int shift = connectionStart[firstIndex] - pairOffset[firstIndex];
                finder.searchConnections(finder.firstStart + firstIndex, position + shift, pairEnd + shift, routes);
                position = pairEnd;
            }
            long[] counter = threadCounter.get();
            counter[0] += routes.routeCount();
            counter[1]++;
            return routes;
        }

        private int lastFirstStartingAtOrBefore(int pair) {
            int low = 0, high = pairOffset.length - 2;
            while (low < high) {
                int middle = (low + high + 1) >>> 1;
                if (pairOffset[middle] <= pair) low = middle;
                else high = middle - 1;
            }
            return low;
        }

        final class PairTask extends RecursiveTask<RouteCollector> {
            private final int start;
            private final int end;

            PairTask(int start, int end) {
                this.start = start;
                this.end = end;
            }

            @Override protected RouteCollector compute() {
                if (end - start <= threshold) return searchPairs(start, end);
                int middle = (start + end) >>> 1;
                PairTask left = new PairTask(start, middle);
                left.fork();
                RouteCollector routes = new PairTask(middle, end).compute();
                routes.merge(left.join());
                return routes;
            }
        }
    }
}
