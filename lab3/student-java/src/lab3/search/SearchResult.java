package lab3.search;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;

public class SearchResult {
    private static final int TOP_SIZE = 10;
    private static final Comparator<WayResult> ORDER = Comparator
            .comparingInt((WayResult way) -> way.price)
            .thenComparingInt(way -> way.duration)
            .thenComparing(way -> way.flightIds, Arrays::compare);

    public long waysCount;
    public final TreeSet<WayResult> top = new TreeSet<>(ORDER);

    public void add(int price, int duration, List<Integer> flightIds) {
        waysCount++;
        if (top.size() == TOP_SIZE && price > top.last().price) {
            return;
        }
        WayResult way = new WayResult();
        way.price = price;
        way.duration = duration;
        way.flightIds = flightIds.stream().mapToInt(Integer::intValue).toArray();
        top.add(way);
        keepTop();
    }

    public void merge(SearchResult other) {
        waysCount += other.waysCount;
        top.addAll(other.top);
        keepTop();
    }

    private void keepTop() {
        while (top.size() > TOP_SIZE) {
            top.pollLast();
        }
    }
}
