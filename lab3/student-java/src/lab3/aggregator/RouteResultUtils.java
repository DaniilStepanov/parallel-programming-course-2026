package lab3.aggregator;

import lab3.Answer;
import lab3.Flight;
import lab3.PriceKey;
import lab3.PriceResult;
import lab3.Search;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class RouteResultUtils {

    private RouteResultUtils() {
    }

    public static Answer buildAnswer(Search s, Map<PriceKey, PriceResult> results) {
        List<Answer.RouteResult> res = new ArrayList<>(s.routes().size());
        for (Search.Route route : s.routes()) {
            res.add(RouteResultUtils.evaluateRoute(route, results));
        }
        return Answer.of(s, res);
    }

    private static Answer.RouteResult evaluateRoute(Search.Route route, Map<PriceKey, PriceResult> results) {
        int total = 0;
        boolean unpriced = false;
        for (Flight f : route.flights()) {
            PriceResult res = results.get(f.priceKey());
            if (res == null || !res.ok()) {
                unpriced = true;
            } else {
                int price = res.priceOf(f.id());
                if (price < 0) {
                    return Answer.RouteResult.NO_SEATS;
                }
                total += price;
            }
        }
        return unpriced ? Answer.RouteResult.UNPRICED : Answer.RouteResult.priced(total);
    }
}