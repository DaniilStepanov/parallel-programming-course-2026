package lab3;

import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;


public class ForkJoinSearch {
    private final SeqSearch sequential;
    private final ForkJoinPool pool;
    private final int threshold;

    public ForkJoinSearch(
            SeqSearch sequential,
            ForkJoinPool pool,
            int threshold
    ) {
        if (threshold < 1) {
            throw new IllegalArgumentException("threshold must be positive");
        }

        this.sequential = sequential;
        this.pool = pool;
        this.threshold = threshold;
    }

    public SeqSearch.Result search(int from, int to, int day) {
        SeqSearch.Range range = sequential.firstFlights(from, day);
        return pool.invoke(
                new SearchTask(from, to, range.begin(), range.end())
        );
    }

    private final class SearchTask extends RecursiveTask<SeqSearch.Result> {
        private final int from;
        private final int to;
        private final int begin;
        private final int end;

        SearchTask(int from, int to, int begin, int end) {
            this.from = from;
            this.to = to;
            this.begin = begin;
            this.end = end;
        }

        @Override
        protected SeqSearch.Result compute() {
            if (end - begin <= threshold) {
                return sequential.searchRange(from, to, begin, end);
            }

            int middle = begin + (end - begin) / 2;

            SearchTask left = new SearchTask(from, to, begin, middle);
            SearchTask right = new SearchTask(from, to, middle, end);

            left.fork();
            SeqSearch.Result rightResult = right.compute();
            SeqSearch.Result leftResult = left.join();

            return SeqSearch.Result.merge(
                    List.of(leftResult, rightResult)
            );

        }
    }

}
