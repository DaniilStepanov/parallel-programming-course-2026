package lab3.stage1;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class QueryReader {
    private QueryReader() {}

    public static List<Query> read(Path file) throws IOException {
        List<Query> queries = new ArrayList<>();
        int id = 0;
        for (String line : Files.readAllLines(file)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if(trimmed.matches("--.*")) continue;
            queries.add(parse(trimmed, ++id));
        }
        return queries;
    }

    static Query parse(String line, int id) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length != 3) {
            throw new IllegalArgumentException("Некорректная строка запроса: \"" + line + "\"");
        }
        return new Query(id, parts[0], parts[1], Integer.parseInt(parts[2]));
    }
}
