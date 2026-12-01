package lab3.stage1.parallel3;

import lab3.stage1.TopList;

import java.util.ArrayList;
import java.util.List;

/**
 * Результат фазы сборки: число маршрутов, top-10 и куски пар {@code (f0, f1)}.
 *
 * <p>Пары хранятся списком кусков (по куску на лист), чтобы слияние на внутренних узлах
 * НЕ копировало данные: конкатенация списков — O(число кусков), а разворот в один массив
 * делается один раз в корне — O(n). Прежний вариант копировал на каждом узле
 * ({@code Arrays.copyOf} + {@code arraycopy}) и давал O(n·log n) копирования.
 */
public record BuildResult(long count, TopList top, List<long[]> chunks) {

    /** Слияние двух результатов: куски конкатенируются (данные не копируются). */
    static BuildResult merge(BuildResult l, BuildResult r) {
        List<long[]> all = new ArrayList<>(l.chunks.size() + r.chunks.size());
        all.addAll(l.chunks);
        all.addAll(r.chunks);
        TopList top = l.top;
        r.top.mergeInto(top);
        return new BuildResult(l.count + r.count, top, all);
    }

    /** Развернуть все куски в один массив: один проход, O(n). Вызывается один раз в корен. */
    public long[] pairs() {
        int total = 0;
        for (long[] c : chunks) {
            total += c.length;
        }
        long[] out = new long[total];
        int pos = 0;
        for (long[] c : chunks) {
            System.arraycopy(c, 0, out, pos, c.length);
            pos += c.length;
        }
        return out;
    }
}
