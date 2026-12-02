package lab3.stage1;

import java.util.List;

interface RouteSearch extends AutoCloseable {
    record Result(RouteCollector routes, List<Long> routesPerThread, List<Long> tasksPerThread) {}

    Result search(RouteFinder finder) throws InterruptedException;

    @Override default void close() {}
}
