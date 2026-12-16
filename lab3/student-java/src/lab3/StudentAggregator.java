package lab3;

import java.util.concurrent.CompletableFuture;

/** Your stage 2 solution. Run: ./run.sh --impl lab3.StudentAggregator --rate 100 */
public class StudentAggregator implements Aggregator {
    private final Aggregator aggregator;

    public StudentAggregator(Kit kit) {
        String version = kit.options().getOrDefault("version", "blocking");
        aggregator = switch (version) {
            case "blocking" -> new BlockingAggregator(kit);
            case "async" -> new AsyncAggregator(kit);
            default -> throw new IllegalArgumentException("unknown version " + version + ", expected blocking or async");
        };
    }

    @Override public CompletableFuture<Answer> search(Search search) {
        return aggregator.search(search);
    }

    @Override public void close() throws Exception {
        aggregator.close();
    }
}
