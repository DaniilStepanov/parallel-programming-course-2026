package lab3.stage1;

public record Query(int id, String from, String to, int day) {
    public String toFormatString() {
        return "Q%d %s %s %d".formatted(id, from, to, day);
    }
}
