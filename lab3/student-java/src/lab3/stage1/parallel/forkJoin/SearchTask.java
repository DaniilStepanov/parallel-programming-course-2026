package lab3.stage1.parallel.forkJoin;

import lab3.stage1.RouteSearch;
import lab3.stage1.SearchResult;

import java.util.List;
import java.util.concurrent.RecursiveTask;

final class SearchTask extends RecursiveTask<SearchResult> {

    private final RouteSearch routeSearch;
    private final List<Integer> firstFlights;
    private final int start;
    private final int end;
    private final int fromId;
    private final int toId;
    private final int threshold;

    SearchTask(RouteSearch routeSearch, List<Integer> firstFlights, int start, int end,
               int fromId, int toId, int threshold) {
        this.routeSearch = routeSearch;
        this.firstFlights = firstFlights;
        this.start = start;
        this.end = end;
        this.fromId = fromId;
        this.toId = toId;
        this.threshold = threshold;
    }

    @Override
    protected SearchResult compute() {
        if (end - start <= threshold) {
            return routeSearch.searchRange(firstFlights, start, end, fromId, toId);
        }

        int mid = start + (end - start) / 2;
        var left = new SearchTask(routeSearch, firstFlights, start, mid, fromId, toId, threshold);
        var right = new SearchTask(routeSearch, firstFlights, mid, end, fromId, toId, threshold);

        left.fork();
        SearchResult rightResult = right.compute();
        SearchResult leftResult = left.join();

        return routeSearch.merge(List.of(leftResult, rightResult));
    }
}
