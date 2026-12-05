package lab3.stage1.solver;

import lab3.stage1.Query;

import java.util.List;

/**
 * Solves a single route query (find every valid route with at most two stops and the cheapest ten).
 * Implementations may be sequential or parallel.
 */
public interface QuerySolver {

    /** Result of solving one query. */
    record QueryResult(long count, List<RouteRes> top) {}

    /** One route kept in the top list: total price, total travel minutes, and the flight ids in order. */
    record RouteRes(int price, int time, int[] flightIds) {}

    QueryResult solve(Query query);
}