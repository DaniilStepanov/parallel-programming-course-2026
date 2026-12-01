package lab3.stage1.parallel3;

import java.util.Arrays;

/** Простой растущий массив long (чтобы не знать заранее число элементов). */
public final class LongList {
    private long[] data = new long[1024];
    private int size = 0;

    public void add(long value) {
        if (size == data.length) {
            data = Arrays.copyOf(data, data.length * 2);
        }
        data[size++] = value;
    }

    public long[] toArray() {
        return Arrays.copyOf(data, size);
    }
}
