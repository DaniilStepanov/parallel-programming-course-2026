package lab3.stage1;

import java.util.List;

final class SequentialSearch implements RouteSearch {
    @Override public Result search(RouteFinder finder) {
        RouteCollector routes = new RouteCollector();
        finder.searchFirstFlights(finder.firstStart, finder.firstEnd, routes);
        return new Result(routes, List.of(routes.routeCount()), List.of(1L));
    }
}
