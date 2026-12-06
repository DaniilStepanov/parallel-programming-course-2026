package lab3.stage1.solver;

import lab3.stage1.Query;

import java.util.List;

/**
 * Solves a single route query (find every valid route with at most two stops and the cheapest ten).
 * Implementations may be sequential or parallel.
 *
 * <p>Every solver also reports the "work" (number of routes enumerated) performed by the most recent
 * {@link #solve}, attributed to individual worker threads. The benchmarking mode of {@code lab3.stage1.Main}
 * uses this to draw per-thread load charts.
 */
public interface QuerySolver {

    /** Result of solving one query. */
    record QueryResult(long count, List<RouteRes> top) {}

    /** One route kept in the top list: total price, total travel minutes, and the flight ids in order. */
    record RouteRes(int price, int time, int[] flightIds) {}

    QueryResult solve(Query query);

    /**
     * Work (routes enumerated) attributed to each worker for the most recent {@link #solve}. Index 0 is the
     * first worker; sequential solvers report a single lane; the length is the number of worker lanes.
     */
    long[] lastThreadWork();

    /** Total work (all worker lanes combined) of the most recent solve. */
    long lastTotalWork();
}