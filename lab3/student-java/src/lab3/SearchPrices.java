package lab3;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

final class SearchPrices {
    private final Search search;
    private final List<PriceKey> keys;
    private final Map<PriceKey, PriceResult> answeredKeys = new ConcurrentHashMap<>();

    SearchPrices(Search search) {
        this.search = search;
        Set<PriceKey> uniqueKeys = new LinkedHashSet<>();
        for (Search.Route route : search.routes())
            for (Flight flight : route.flights()) uniqueKeys.add(flight.priceKey());
        keys = List.copyOf(uniqueKeys);
    }

    List<PriceKey> keys() {
        return keys;
    }

    void record(PriceKey key, PriceResult result) {
        answeredKeys.put(key, result);
    }

    Answer toAnswer() {
        List<Answer.RouteResult> results = new ArrayList<>(search.routes().size());
        for (Search.Route route : search.routes()) results.add(priceRoute(route));
        return Answer.of(search, results);
    }

    private Answer.RouteResult priceRoute(Search.Route route) {
        int total = 0;
        boolean allPriced = true;
        for (Flight flight : route.flights()) {
            PriceResult result = answeredKeys.get(flight.priceKey());
            if (result == null) {
                allPriced = false;
                continue;
            }
            int price = result.priceOf(flight.id());
            if (price < 0) return Answer.RouteResult.NO_SEATS;
            total += price;
        }
        return allPriced ? Answer.RouteResult.priced(total) : Answer.RouteResult.UNPRICED;
    }
}
