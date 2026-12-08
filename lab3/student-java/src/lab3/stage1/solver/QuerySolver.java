package lab3.stage1.solver;

import lab3.stage1.Query;

import java.util.List;

public interface QuerySolver {

    record QueryResult(long count, List<RouteRes> top) {}

    record RouteRes(int price, int time, int[] flightIds) {}

    QueryResult solve(Query query);

    long[] lastThreadWork();

    long lastTotalWork();
}