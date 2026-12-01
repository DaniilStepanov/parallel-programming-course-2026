package lab3.stage1;

import lab3.Schedule;

import java.util.Arrays;

/**
 * Индекс рейсов расписания. Строится один раз, дальше только читается.
 *
 * <p>Держит два отсортированных массива ключей:
 * <ul>
 *   <li>{@code byFrom} — ключ {@code [from | dep | flightId]}: сгруппировано по аэропорту вылета,
 *       внутри — по времени вылета. Отвечает на вопрос «рейсы из X с dep в диапазоне».</li>
 *   <li>{@code byPair} — ключ {@code [from | to | dep | flightId]}: сгруппировано по паре
 *       (from, to), внутри — по времени. Отвечает на вопрос «рейсы из X в Y с dep в диапазоне».</li>
 * </ul>
 * Любой диапазон находится двумя бинарными поисками: lower bound по нижней границе времени
 * и по верхней границе + 1.
 *
 * <p>Дополнительно хранятся поля {@code toOf}/{@code arrOf} (по flightId), чтобы не читать
 * memory-mapped файл в горячем цикле.
 */
public final class ScheduleIndex {

    private final Schedule schedule;

    /**
     * Ключ [from | dep | flightId].
     */
    private final long[] byFrom;
    /**
     * Ключ [from | to | dep | flightId].
     */
    private final long[] byPair;
    /**
     * Рейсы аэропорта a лежат в byFrom[blockStart[a] .. blockStart[a + 1]).
     */
    private final int[] blockStart;

    // Ширины полей ключа (в битах).
    private final int flightIdBits;
    private final int depBits;

    // Сдвиги полей внутри ключа byFrom.
    private final int fromKeyDepShift;
    private final int fromKeyFromShift;
    // Сдвиги полей внутри ключа byPair.
    private final int pairKeyDepShift;
    private final int pairKeyToShift;
    private final int pairKeyFromShift;

    // Поля рейса по flightId.
    private final int[] toOf;
    private final int[] arrOf;
    private final int[] priceOf;
    private final int[] depOf;

    private ScheduleIndex(Schedule schedule,
                          long[] byFrom, long[] byPair, int[] blockStart,
                          int flightIdBits, int depBits,
                          int fromKeyDepShift, int fromKeyFromShift,
                          int pairKeyDepShift, int pairKeyToShift, int pairKeyFromShift,
                          int[] toOf, int[] arrOf, int[] priceOf, int[] depOf) {
        this.schedule = schedule;
        this.byFrom = byFrom;
        this.byPair = byPair;
        this.blockStart = blockStart;
        this.flightIdBits = flightIdBits;
        this.depBits = depBits;
        this.fromKeyDepShift = fromKeyDepShift;
        this.fromKeyFromShift = fromKeyFromShift;
        this.pairKeyDepShift = pairKeyDepShift;
        this.pairKeyToShift = pairKeyToShift;
        this.pairKeyFromShift = pairKeyFromShift;
        this.toOf = toOf;
        this.arrOf = arrOf;
        this.priceOf = priceOf;
        this.depOf = depOf;
    }

    /**
     * Строит оба индекса и вспомогательные массивы. Вызывается один раз.
     */
    public static ScheduleIndex build(Schedule schedule) {
        int n = schedule.nFlights;

        int[] toOf = new int[n];
        int[] arrOf = new int[n];
        int[] priceOf = new int[n];
        int[] depOf = new int[n];
        int maxDep = 0;
        for (int id = 0; id < n; id++) {
            toOf[id] = schedule.to(id);
            arrOf[id] = schedule.arr(id);
            priceOf[id] = schedule.price(id);

            int dep = schedule.dep(id);
            depOf[id] = dep;
            if (dep > maxDep) maxDep = dep;
        }

        int flightIdBits = bitsFor(n - 1);
        int depBits = bitsFor(maxDep);
        int airportBits = bitsFor(schedule.nAirports - 1);   // хватает и для from, и для to

        requireFits("byFrom", flightIdBits + depBits + airportBits);
        requireFits("byPair", flightIdBits + depBits + 2 * airportBits);

        int fromKeyDepShift = flightIdBits;
        int fromKeyFromShift = fromKeyDepShift + depBits;

        int pairKeyDepShift = flightIdBits;
        int pairKeyToShift = pairKeyDepShift + depBits;
        int pairKeyFromShift = pairKeyToShift + airportBits;

        long[] byFrom = new long[n];
        long[] byPair = new long[n];
        for (int id = 0; id < n; id++) {
            int from = schedule.from(id);
            int to = schedule.to(id);
            int dep = schedule.dep(id);
            byFrom[id] = ((long) from << fromKeyFromShift) | ((long) dep << fromKeyDepShift) | id;
            byPair[id] = ((long) from << pairKeyFromShift)
                    | ((long) to << pairKeyToShift)
                    | ((long) dep << pairKeyDepShift)
                    | id;
        }
        Arrays.sort(byFrom);
        Arrays.sort(byPair);

        int[] blockStart = buildBlockStart(byFrom, schedule.nAirports, fromKeyFromShift);

        return new ScheduleIndex(schedule, byFrom, byPair, blockStart,
                flightIdBits, depBits,
                fromKeyDepShift, fromKeyFromShift,
                pairKeyDepShift, pairKeyToShift, pairKeyFromShift,
                toOf, arrOf, priceOf, depOf);
    }

    /**
     * Границы аэропортов: рейсы аэропорта a лежат в byFrom[blockStart[a] .. blockStart[a + 1]).
     */
    private static int[] buildBlockStart(long[] byFrom, int nAirports, int fromShift) {
        int[] start = new int[nAirports + 1];
        for (long key : byFrom) {
            start[(int) (key >>> fromShift) + 1]++;
        }
        for (int a = 0; a < nAirports; a++) {
            start[a + 1] += start[a];
        }
        return start;
    }

    private static int bitsFor(int maxValue) {
        return maxValue <= 0 ? 1 : 32 - Integer.numberOfLeadingZeros(maxValue);
    }

    private static void requireFits(String keyName, int totalBits) {
        if (totalBits > 64) {
            throw new IllegalStateException("Ключ " + keyName + " не помещается в long (" + totalBits + " бит)");
        }
    }

    private long fromKey(int from, int dep, int flightId) {
        return ((long) from << fromKeyFromShift) | ((long) dep << fromKeyDepShift) | flightId;
    }

    private long pairKey(int from, int to, int dep, int flightId) {
        return ((long) from << pairKeyFromShift)
                | ((long) to << pairKeyToShift)
                | ((long) dep << pairKeyDepShift)
                | flightId;
    }

    /**
     * Первая позиция, где keys[pos] >= target (весь массив отсортирован).
     */
    private static int lowerBound(long[] keys, long target) {
        int lo = 0, hi = keys.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (keys[mid] < target) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    private static long mask(int bits) {
        return (1L << bits) - 1;
    }

    /**
     * Значение dep, строго большее {@code maxDep}, но не выходящее за пределы поля dep в ключе.
     * Нужно для верхней границы окна: всё рейсы с dep <= maxDep должны попасть в окно.
     */
    private int depAfter(int maxDep) {
        return Math.min(maxDep + 1, (1 << depBits) - 1);
    }

    // ---- диапазоны в byFrom: «рейсы из аэропорта, dep в [minDep, maxDep]» ----

    public int windowStart(int airport, int minDep) {
        return lowerBound(byFrom, fromKey(airport, minDep, 0));
    }

    public int windowEnd(int airport, int maxDep) {
        return lowerBound(byFrom, fromKey(airport, depAfter(maxDep), 0));
    }

    // ---- диапазоны в byPair: «рейсы from -> to, dep в [minDep, maxDep]» ----

    public int pairWindowStart(int from, int to, int minDep) {
        return lowerBound(byPair, pairKey(from, to, minDep, 0));
    }

    public int pairWindowEnd(int from, int to, int maxDep) {
        return lowerBound(byPair, pairKey(from, to, depAfter(maxDep), 0));
    }

    // ---- доступ к элементам индексов ----

    public int flightIdAt(int pos) {
        return (int) (byFrom[pos] & mask(flightIdBits));
    }

    public int depAt(int pos) {
        return (int) ((byFrom[pos] >>> fromKeyDepShift) & mask(depBits));
    }

    public int fromAt(int pos) {
        return (int) (byFrom[pos] >>> fromKeyFromShift);
    }

    public int pairFlightIdAt(int pos) {
        return (int) (byPair[pos] & mask(flightIdBits));
    }

    // ---- поля рейса по flightId ----

    public int toOf(int flightId) {
        return toOf[flightId];
    }

    public int arrOf(int flightId) {
        return arrOf[flightId];
    }

    public int priceOf(int flightId) {
        return priceOf[flightId];
    }

    public int depOf(int flightId) {
        return depOf[flightId];
    }

    // ---- прочее ----

    public Schedule schedule() {
        return schedule;
    }

    public int nFlights() {
        return byFrom.length;
    }

    public int airportStart(int airport) {
        return blockStart[airport];
    }

    public int airportEnd(int airport) {
        return blockStart[airport + 1];
    }

    /**
     * Упаковка рейса в ключ byFrom (для тестов round-trip).
     */
    public long pack(int flightId) {
        return fromKey(schedule.from(flightId), schedule.dep(flightId), flightId);
    }

    public int flightIdOf(long key) {
        return (int) (key & mask(flightIdBits));
    }

    public int depOf(long key) {
        return (int) ((key >>> fromKeyDepShift) & mask(depBits));
    }

    public int fromOf(long key) {
        return (int) (key >>> fromKeyFromShift);
    }
}
