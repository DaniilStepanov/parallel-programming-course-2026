package lab3.stage1;

@FunctionalInterface
public interface Search {
    SearchResult search(String from, String to, int day);
}
