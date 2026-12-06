package lab3.stage1;

import lab3.Schedule;

import java.util.Arrays;

/**
 * Flight index built once before any query. Two parallel structures, both sorted by departure minute and
 * packed into a single long per flight to minimise cache misses:
 * <ul>
 *   <li>direct: per source airport, every departing flight. Used for the first two legs.</li>
 *   <li>reverse: per destination airport, every arriving flight (bucket otherEnd = source), with per-source
 *       subranges. Used to enumerate the third leg directly into the destination without scanning a whole hub.</li>
 * </ul>
 * <p>
 * Packed long layout: {@code (otherEnd << 49) | (dep << 25) | flightId}, so a bucket sorts by
 * source, then departure minute, then flight id, which makes range lookups exact binary searches.
 */
public final class Index {
    private static final long ID_BITS = 0x1FFFFFFL;
    private static final int DEP_SHIFT = 25;
    private static final long DEP_MASK = 0xFFFFFFL;
    private static final int OTHER_SHIFT = 49;

    private final Schedule schedule;

    private final long[][] directKeys;
    private final int[][] directArr;
    private final int[][] directPrice;
    private final int[][] directTo;

    private final long[][] reverseKeys;
    private final int[][] reverseArr;
    private final int[][] reversePrice;
    /** reverseOffsets[destAirport][otherEnd] and [otherEnd + 1] bound the slice of flights otherEnd -> destAirport. */
    private final int[][] reverseOffsets;

    Index(Schedule schedule) {
        this.schedule = schedule;
        int airports = schedule.nAirports;

        int[] directCount = new int[airports];
        int[] reverseCount = new int[airports];
        for (int flight = 0; flight < schedule.nFlights; flight++) {
            directCount[schedule.from(flight)]++;
            reverseCount[schedule.to(flight)]++;
        }

        this.directKeys = new long[airports][];
        this.directArr = new int[airports][];
        this.directPrice = new int[airports][];
        this.directTo = new int[airports][];
        this.reverseKeys = new long[airports][];
        this.reverseArr = new int[airports][];
        this.reversePrice = new int[airports][];
        this.reverseOffsets = new int[airports][];

        for (int airport = 0; airport < airports; airport++) {
            this.directKeys[airport] = new long[directCount[airport]];
            this.reverseKeys[airport] = new long[reverseCount[airport]];
        }

        for (int flight = 0; flight < schedule.nFlights; flight++) {
            int source = schedule.from(flight);
            this.directKeys[source][--directCount[source]] = Index.pack(0, schedule.dep(flight), flight);
            int dest = schedule.to(flight);
            this.reverseKeys[dest][--reverseCount[dest]] = Index.pack(source, schedule.dep(flight), flight);
        }

        java.util.stream.IntStream.range(0, airports).parallel().forEach(this::buildBucket);
    }

    private void buildBucket(int airport) {
        long[] scheduleDirect = this.directKeys[airport];
        Arrays.sort(scheduleDirect);
        int directSize = scheduleDirect.length;
        int[] arr = new int[directSize];
        int[] price = new int[directSize];
        int[] to = new int[directSize];
        for (int i = 0; i < directSize; i++) {
            int id = Index.unpackId(scheduleDirect[i]);
            arr[i] = this.schedule.arr(id);
            price[i] = this.schedule.price(id);
            to[i] = this.schedule.to(id);
        }
        this.directArr[airport] = arr;
        this.directPrice[airport] = price;
        this.directTo[airport] = to;

        long[] reverseList = this.reverseKeys[airport];
        Arrays.sort(reverseList);
        int reverseSize = reverseList.length;
        int[] reverseArr = new int[reverseSize];
        int[] reversePrice = new int[reverseSize];
        for (int i = 0; i < reverseSize; i++) {
            int id = Index.unpackId(reverseList[i]);
            reverseArr[i] = this.schedule.arr(id);
            reversePrice[i] = this.schedule.price(id);
        }
        this.reverseArr[airport] = reverseArr;
        this.reversePrice[airport] = reversePrice;
        this.reverseOffsets[airport] = Index.buildOffsets(reverseList, this.schedule.nAirports);
    }

    /** Index range of all flights out of {@code airport} with departure in [after, before] inclusive. */
    public long directRange(int airport, int after, int before) {
        long[] keys = this.directKeys[airport];
        int from = Index.lowerBound(keys, 0, keys.length, Index.pack(0, after, 0));
        int to = Index.upperBound(keys, from, keys.length, Index.pack(0, before, (int) Index.ID_BITS));
        return Index.range(from, to);
    }

    /** Index range of flights otherEnd -> {@code destAirport} with departure in [after, before] inclusive. */
    public long reverseRange(
            int destAirport,
            int otherEnd,
            int after,
            int before
    ) {
        long[] keys = this.reverseKeys[destAirport];
        int[] offsets = this.reverseOffsets[destAirport];
        int sliceStart = offsets[otherEnd];
        int sliceEnd = offsets[otherEnd + 1];
        int from = Index.lowerBound(keys, sliceStart, sliceEnd, Index.pack(otherEnd, after, 0));
        int to = Index.upperBound(keys, from, sliceEnd, Index.pack(otherEnd, before, (int) Index.ID_BITS));
        return Index.range(from, to);
    }

    public static int rangeFrom(long range) {
        return (int) (range >>> 32);
    }

    public static int rangeTo(long range) {
        return (int) range;
    }

    private static long range(int from, int to) {
        return ((long) from << 32) | (to & 0xFFFFFFFFL);
    }

    int directDep(int airport, int pos) {
        return (int) ((this.directKeys[airport][pos] >>> Index.DEP_SHIFT) & Index.DEP_MASK);
    }

    int directId(int airport, int pos) {
        return Index.unpackId(this.directKeys[airport][pos]);
    }

    int directArr(int airport, int pos) {
        return this.directArr[airport][pos];
    }

    int directPrice(int airport, int pos) {
        return this.directPrice[airport][pos];
    }

    int directTo(int airport, int pos) {
        return this.directTo[airport][pos];
    }

    int reverseId(int destAirport, int pos) {
        return Index.unpackId(this.reverseKeys[destAirport][pos]);
    }

    int reverseArr(int destAirport, int pos) {
        return this.reverseArr[destAirport][pos];
    }

    int reversePrice(int destAirport, int pos) {
        return this.reversePrice[destAirport][pos];
    }

    public long[] directKeysOf(int airport) {
        return this.directKeys[airport];
    }

    public int[] directArrOf(int airport) {
        return this.directArr[airport];
    }

    public int[] directPriceOf(int airport) {
        return this.directPrice[airport];
    }

    public int[] directToOf(int airport) {
        return this.directTo[airport];
    }

    public long[] reverseKeysOf(int destAirport) {
        return this.reverseKeys[destAirport];
    }

    public int[] reverseArrOf(int destAirport) {
        return this.reverseArr[destAirport];
    }

    public int[] reversePriceOf(int destAirport) {
        return this.reversePrice[destAirport];
    }

    public static int unpackId(long packed) {
        return (int) (packed & Index.ID_BITS);
    }

    private static int unpackOther(long packed) {
        return (int) (packed >>> Index.OTHER_SHIFT);
    }

    private static long pack(int otherEnd, int dep, int flightId) {
        return ((long) otherEnd << Index.OTHER_SHIFT)
                | ((dep & Index.DEP_MASK) << Index.DEP_SHIFT)
                | (flightId & Index.ID_BITS);
    }

    private static int[] buildOffsets(long[] keys, int nAirports) {
        int[] offsets = new int[nAirports + 1];
        int prevEnd = 0;
        for (int i = 0; i < keys.length; i++) {
            int otherEnd = Index.unpackOther(keys[i]);
            while (prevEnd < otherEnd) {
                offsets[++prevEnd] = i;
            }
        }
        while (prevEnd < nAirports) {
            offsets[++prevEnd] = keys.length;
        }
        return offsets;
    }

    private static int lowerBound(
            long[] arr,
            int lo,
            int hi,
            long target
    ) {
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (arr[mid] < target) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static int upperBound(
            long[] arr,
            int lo,
            int hi,
            long target
    ) {
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (arr[mid] <= target) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }
}