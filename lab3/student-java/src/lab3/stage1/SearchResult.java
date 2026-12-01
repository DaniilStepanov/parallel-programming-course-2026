package lab3.stage1;

import java.util.ArrayList;
import java.util.List;

/** count — число всех найденных маршрутов; top — готовые строки top-10. */
public record SearchResult(long count, List<String> top) {
    List<String> toLines(Query query, long ms) {
        List<String> out = new ArrayList<>(1 + top.size());
        out.add("%s count=%d ms=%d".formatted(query.toFormatString(), count, ms));
        out.addAll(top);
        return out;
    }
}
