package lab3;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public final class Stage2Check {
    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        Flight a = new Flight(1, "AB", "AAA", "BBB", 10, 90, 100);
        Flight b = new Flight(2, "CD", "BBB", "CCC", 170, 250, 200);
        Flight extra = new Flight(3, "AB", "AAA", "BBB", 15, 100, 170);
        Search search = new Search(1, "AAA", "CCC", 0, List.of(
                new Search.Route(List.of(a, b)), new Search.Route(List.of(extra, b))), 0);
        SearchPrices prices = new SearchPrices(search);
        require(prices.keys().size() == 2, "duplicate PriceKey");
        require(prices.toAnswer().partial(), "no prices yet");
        prices.record(a.priceKey(), new PriceResult(PriceResult.Kind.OK, new int[]{1}, new int[]{123}));
        Answer partial = prices.toAnswer();
        require(partial.routes().get(0).equals(Answer.RouteResult.UNPRICED), "missing second leg");
        require(partial.routes().get(1).equals(Answer.RouteResult.NO_SEATS), "NO_SEATS takes priority");
        prices.record(b.priceKey(), new PriceResult(PriceResult.Kind.OK, new int[]{2}, new int[]{200}));
        Answer result = prices.toAnswer();
        require(result.routes().get(0).equals(Answer.RouteResult.priced(323)), "live total");
        require(result.top().equals(List.of(0)) && !result.partial(), "exclude unavailable route");

        AirlineGate gate = new AirlineGate(1);
        AtomicInteger started = new AtomicInteger();
        gate.submit(Long.MAX_VALUE, () -> { started.incrementAndGet(); return true; });
        for (int i = 0; i < 10_000; i++) gate.submit(0, () -> false);
        gate.submit(Long.MAX_VALUE, () -> { started.incrementAndGet(); return true; });
        require(started.get() == 1, "limit exceeded");
        gate.release();
        require(started.get() == 2, "expired queue blocks progress");
        gate.release();
        System.out.println("Stage2Check OK");
    }
}
