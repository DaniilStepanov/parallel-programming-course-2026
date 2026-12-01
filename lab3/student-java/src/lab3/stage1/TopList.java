package lab3.stage1;

import java.util.ArrayList;
import java.util.List;

public class TopList {
    private record Entry(int price, int duration, int id0, int id1, int id2) {
        public boolean better(Entry other) {
            return TopList.better(price, duration, id0, id1, id2, other);
        }
    }

    private final Entry[] entries;   // длина = size (например, 10)
    private int occupied = 0;


    public TopList(int size) {
        entries = new Entry[size];
    }

    public void add(int price, int duration, int id0, int id1, int id2) {
        if (occupied == entries.length && !better(price, duration, id0, id1, id2, entries[entries.length - 1])) return;

        int pos = 0;
        while (pos < occupied && !better(price, duration, id0, id1, id2, entries[pos])) {
            pos++;
        }

        if(occupied < entries.length) occupied++;

        for (int i = occupied - 1; i > pos; i--) {
            entries[i] = entries[i - 1];
        }
        entries[pos] = new Entry(price, duration, id0, id1, id2);
    }

    private void add(Entry e) {
        add(e.price, e.duration, e.id0, e.id1, e.id2);
    }

    static boolean better(int price, int duration, int id0, int id1, int id2, Entry e) {
        if (price != e.price) return price < e.price;
        if (duration != e.duration) return duration < e.duration;
        if (id0 != e.id0) return id0 < e.id0;
        if (id1 != e.id1) return id1 < e.id1;
        return id2 < e.id2;
    }

    public List<String> toLines() {
        List<String> top = new ArrayList<>(10);
        for (int i = 0; i < occupied; i++) {
            Entry e = entries[i];

            StringBuilder sb = new StringBuilder("  %d %d %d".formatted(e.price, e.duration, e.id0));
            if (e.id1 != -1) {
                sb.append("-%d".formatted(e.id1));
            }
            if (e.id2 != -1) {
                sb.append("-%d".formatted(e.id2));
            }

            top.add(sb.toString());
        }

        return top;
    }

    public void mergeInto(TopList other) {
        for (int j = 0; j < this.occupied; j++) {
            other.add(this.entries[j]);
        }
    }
}
