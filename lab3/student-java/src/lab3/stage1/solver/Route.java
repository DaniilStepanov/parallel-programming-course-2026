package lab3.stage1.solver;

import java.util.Comparator;

/**
 * One candidate route: total price, total travel minutes, and up to three flight ids (unused trailing ids are
 * -1). Shared by the sequential and ForkJoin solvers and by their merge logic so the total ordering is defined
 * exactly once.
 */
final class Route implements Comparable<Route> {
    /** Total order matching the reference solver: price, travel time, then lexicographic flight ids. */
    static final Comparator<Route> ORDERING = (left, right) -> {
        if (left.price != right.price) {
            return Integer.compare(left.price, right.price);
        }
        if (left.travelMinutes != right.travelMinutes) {
            return Integer.compare(left.travelMinutes, right.travelMinutes);
        }
        if (left.flightId1 != right.flightId1) {
            return Integer.compare(left.flightId1, right.flightId1);
        }
        if (left.flightId2 != right.flightId2) {
            return Integer.compare(left.flightId2, right.flightId2);
        }
        return Integer.compare(left.flightId3, right.flightId3);
    };

    final int price;
    final int travelMinutes;
    final int flightId1;
    final int flightId2;
    final int flightId3;

    Route(
            int price,
            int travelMinutes,
            int flightId1,
            int flightId2,
            int flightId3
    ) {
        this.price = price;
        this.travelMinutes = travelMinutes;
        this.flightId1 = flightId1;
        this.flightId2 = flightId2;
        this.flightId3 = flightId3;
    }

    @Override
    public int compareTo(Route other) {
        return Route.ORDERING.compare(this, other);
    }

    static Route from(QuerySolver.RouteRes res) {
        int[] ids = res.flightIds();
        int f1 = ids.length > 0 ? ids[0] : -1;
        int f2 = ids.length > 1 ? ids[1] : -1;
        int f3 = ids.length > 2 ? ids[2] : -1;
        return new Route(res.price(), res.time(), f1, f2, f3);
    }

    QuerySolver.RouteRes toResult() {
        int length = this.flightId3 >= 0 ? 3 : (this.flightId2 >= 0 ? 2 : 1);
        int[] ids = new int[length];
        ids[0] = this.flightId1;
        if (length > 1) {
            ids[1] = this.flightId2;
        }
        if (length > 2) {
            ids[2] = this.flightId3;
        }
        return new QuerySolver.RouteRes(this.price, this.travelMinutes, ids);
    }
}