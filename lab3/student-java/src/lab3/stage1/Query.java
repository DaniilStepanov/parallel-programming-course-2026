package lab3.stage1;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One route query: FROM TO D, meaning "from airport, to airport, departure day". */
public final class Query {
    private static final Pattern LINE_PATTERN =
            Pattern.compile("^([A-Z]{3})\\s+([A-Z]{3})\\s+(\\d+)$");

    private final String from;
    private final String to;
    private final int day;

    public Query(String from, String to, int day) {
        this.from = from;
        this.to = to;
        this.day = day;
    }

    public String from() { return this.from; }
    public String to() { return this.to; }
    public int day() { return this.day; }

    public static Query parseLine(String line) {
        line = line.trim();
        if (line.isEmpty()) {
            throw new IllegalArgumentException("empty route line");
        }

        Matcher matcher = LINE_PATTERN.matcher(line);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("invalid format for query: " + line);
        }

        String from = matcher.group(1);
        String to = matcher.group(2);
        int day = Integer.parseInt(matcher.group(3));

        return new Query(from, to, day);
    }

    @Override
    public String toString() {
        return this.from + " " + this.to + " " + this.day;
    }
}