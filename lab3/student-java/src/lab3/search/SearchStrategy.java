package lab3.search;

public interface SearchStrategy extends AutoCloseable {
    SearchResult search(Query query);

    @Override
    default void close() {}
}
