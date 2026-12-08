package lab3.stage1.solver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

final class LocalTopK implements TopResult {
    static final int CAPACITY = 10;

    private static final Comparator<Route> WORST_FIRST = Route.ORDERING.reversed();

    private final PriorityQueue<Route> worstFirst = new PriorityQueue<>(
            LocalTopK.CAPACITY + 1,
            LocalTopK.WORST_FIRST
    );

    @Override
    public int worstPrice() {
        return this.worstFirst.size() < LocalTopK.CAPACITY
                ? Integer.MAX_VALUE
                : this.worstFirst.peek().price;
    }

    @Override
    public void offer(
            int flightId1,
            int flightId2,
            int flightId3,
            int price,
            int travelMinutes
    ) {
        if (this.worstFirst.size() < LocalTopK.CAPACITY) {
            this.worstFirst.add(new Route(
                    price,
                    travelMinutes,
                    flightId1,
                    flightId2,
                    flightId3
            ));
            return;
        }
        Route candidate = new Route(
                price,
                travelMinutes,
                flightId1,
                flightId2,
                flightId3
        );
        Route worst = this.worstFirst.peek();
        if (candidate.compareTo(worst) < 0) {
            this.worstFirst.poll();
            this.worstFirst.add(candidate);
        }
    }

    List<QuerySolver.RouteRes> sorted() {
        Route[] copy = this.worstFirst.toArray(new Route[0]);
        Arrays.sort(copy, Route.ORDERING);
        List<QuerySolver.RouteRes> result = new ArrayList<>(copy.length);
        for (Route route : copy) {
            result.add(route.toResult());
        }
        return result;
    }
}