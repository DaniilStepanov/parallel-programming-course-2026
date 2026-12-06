package lab3.stage1.solver;

import lab3.stage1.Index;

/**
 * The route search business logic, shared verbatim by the sequential solver (which scans the whole first-leg
 * range) and by every ForkJoin leaf (which scans a sub-range of the first-leg range). Breaking the first-leg
 * range into independent slices is valid because routes originating from different first flights never
 * interact: each slice produces its own count and its own bounded top-K, and merging them yields the global
 * result. Pruning against the current worst price of a larger (eagerly global) or smaller (per-slice) top-K is
 * always safe, since either bound is at least the true global worst, so nothing that should be kept is ever
 * dropped.
 */
final class RouteSearch {

    static final int MINUTES_PER_DAY = 1440;
    static final int MIN_TRANSFER_MINUTES = 60;
    static final int MAX_TRANSFER_MINUTES = 360;

    /** Scans first legs {@code [f1Start, f1End)} of the already-resolved origin day range, writing into {@code sink}. */
    static long search(
            Index index,
            TopResult sink,
            int originAirport,
            int destinationAirport,
            int f1Start,
            int f1End
    ) {
        return RouteSearch.search(
                index,
                sink,
                originAirport,
                destinationAirport,
                f1Start,
                f1End,
                null
        );
    }

    /**
     * Like {@link #search(Index, TopResult, int, int, int, int)} but with an optional externally-provided pruning
     * bound {@code shared} shared across all workers of one query. When non-null it is used (together with the
     * sink's own bound) as the worst price for pruning third legs, so a cheap route found by any worker lets every
     * worker prune harder. The bound never shrinks below the true global worst, so no top-K candidate is dropped.
     */
    static long search(
            Index index,
            TopResult sink,
            int originAirport,
            int destinationAirport,
            int f1Start,
            int f1End,
            java.util.concurrent.atomic.AtomicInteger shared
    ) {
        long count = 0L;

        long[] originKeys = index.directKeysOf(originAirport);
        int[] originArr = index.directArrOf(originAirport);
        int[] originPrice = index.directPriceOf(originAirport);
        int[] originTo = index.directToOf(originAirport);

        for (int f1 = f1Start; f1 < f1End; f1++) {
            int firstTo = originTo[f1];
            int firstDep = (int) ((originKeys[f1] >>> 25) & 0xFFFFFFL);
            int firstArr = originArr[f1];
            int firstPrice = originPrice[f1];
            int firstId = Index.unpackId(originKeys[f1]);

            if (firstTo == destinationAirport) {
                count++;
                sink.offer(
                        firstId,
                        -1,
                        -1,
                        firstPrice,
                        firstArr - firstDep
                );
                continue;
            }

            long secondRange = index.directRange(
                    firstTo, firstArr + RouteSearch.MIN_TRANSFER_MINUTES, firstArr + RouteSearch.MAX_TRANSFER_MINUTES);
            count += RouteSearch.searchSecondRange(
                    index,
                    sink,
                    originAirport,
                    destinationAirport,
                    firstDep,
                    firstPrice,
                    firstId,
                    firstTo,
                    Index.rangeFrom(secondRange),
                    Index.rangeTo(secondRange),
                    shared
            );
        }

        return count;
    }

    /**
     * Second-leg index range for a single first flight {@code f1}: all flights out of its destination within the
     * transfer window. Recomputed independently of any slice so slices of one heavy first flight stay contiguous.
     */
    static long secondLegRange(Index index, int originAirport, int f1) {
        int firstTo = index.directToOf(originAirport)[f1];
        int firstArr = index.directArrOf(originAirport)[f1];
        return index.directRange(
                firstTo, firstArr + RouteSearch.MIN_TRANSFER_MINUTES, firstArr + RouteSearch.MAX_TRANSFER_MINUTES);
    }

    /**
     * Scans only the second-leg sub-range {@code [f2Start, f2End)} of a single first flight {@code f1}. If
     * {@code f1} lands directly on the destination, the one-flight route is emitted for exactly the sub-range
     * that starts at the row (used as the "first" of the slices), so splitting a heavy first flight across
     * threads neither duplicates nor loses that route.
     */
    static long searchSingleFirst(
            Index index,
            TopResult sink,
            int originAirport,
            int destinationAirport,
            int f1,
            int f2Start,
            int f2End
    ) {
        return RouteSearch.searchSingleFirst(
                index,
                sink,
                originAirport,
                destinationAirport,
                f1,
                f2Start,
                f2End,
                null
        );
    }

    /** Like {@link #searchSingleFirst(Index, TopResult, int, int, int, int, int)} with a shared external prune bound. */
    static long searchSingleFirst(
            Index index,
            TopResult sink,
            int originAirport,
            int destinationAirport,
            int f1,
            int f2Start,
            int f2End,
            java.util.concurrent.atomic.AtomicInteger shared
    ) {
        int firstTo = index.directToOf(originAirport)[f1];
        int firstDep = (int) ((index.directKeysOf(originAirport)[f1] >>> 25) & 0xFFFFFFL);
        int firstArr = index.directArrOf(originAirport)[f1];
        int firstPrice = index.directPriceOf(originAirport)[f1];
        int firstId = Index.unpackId(index.directKeysOf(originAirport)[f1]);

        if (firstTo == destinationAirport) {
            if (f2Start == Index.rangeFrom(RouteSearch.secondLegRange(index, originAirport, f1))) {
                sink.offer(
                        firstId,
                        -1,
                        -1,
                        firstPrice,
                        firstArr - firstDep
                );
                return 1L;
            }
            return 0L;
        }

        return RouteSearch.searchSecondRange(
                index,
                sink,
                originAirport,
                destinationAirport,
                firstDep,
                firstPrice,
                firstId,
                firstTo,
                f2Start,
                f2End,
                shared
        );
    }

    /** Scans second legs {@code [f2Start, f2End)} out of {@code secondAirport} and any completing third legs. */
    private static long searchSecondRange(
            Index index,
            TopResult sink,
            int fromAirport,
            int destinationAirport,
            int firstDep,
            int firstPrice,
            int firstId,
            int secondAirport,
            int f2Start,
            int f2End
    ) {
        return RouteSearch.searchSecondRange(
                index,
                sink,
                fromAirport,
                destinationAirport,
                firstDep,
                firstPrice,
                firstId,
                secondAirport,
                f2Start,
                f2End,
                null
        );
    }

    /** Second-leg scan with an optional shared external prune bound. */
    private static long searchSecondRange(
            Index index,
            TopResult sink,
            int fromAirport,
            int destinationAirport,
            int firstDep,
            int firstPrice,
            int firstId,
            int secondAirport,
            int f2Start,
            int f2End,
            java.util.concurrent.atomic.AtomicInteger shared
    ) {
        long found = 0L;
        int worstPrice = sink.worstPrice();
        if (shared != null && shared.get() < worstPrice) {
            worstPrice = shared.get();
        }

        long[] secondKeys = index.directKeysOf(secondAirport);
        int[] secondArr = index.directArrOf(secondAirport);
        int[] secondPrice = index.directPriceOf(secondAirport);
        int[] secondTo = index.directToOf(secondAirport);

        long[] destReverseKeys = index.reverseKeysOf(destinationAirport);
        int[] destReverseArr = index.reverseArrOf(destinationAirport);
        int[] destReversePrice = index.reversePriceOf(destinationAirport);

        for (int f2 = f2Start; f2 < f2End; f2++) {
            int secondToAirport = secondTo[f2];
            if (secondToAirport == fromAirport) {
                continue;
            }

            int secondArrival = secondArr[f2];
            int secondId = Index.unpackId(secondKeys[f2]);
            int basePrice = firstPrice + secondPrice[f2];

            if (secondToAirport == destinationAirport) {
                found++;
                sink.offer(
                        firstId,
                        secondId,
                        -1,
                        basePrice,
                        secondArrival - firstDep
                );
                int tightened = sink.worstPrice();
                if (tightened < worstPrice) {
                    worstPrice = tightened;
                }
                continue;
            }

            long thirdRange = index.reverseRange(
                    destinationAirport,
                    secondToAirport,
                    secondArrival + RouteSearch.MIN_TRANSFER_MINUTES,
                    secondArrival + RouteSearch.MAX_TRANSFER_MINUTES
            );
            int f3Start = Index.rangeFrom(thirdRange);
            int f3End = Index.rangeTo(thirdRange);
            found += f3End - f3Start;

            int maxF3Price = worstPrice - basePrice;
            if (maxF3Price < 10) {
                continue;
            }

            for (int f3 = f3Start; f3 < f3End; f3++) {
                int f3Price = destReversePrice[f3];
                if (f3Price <= maxF3Price) {
                    sink.offer(
                            firstId,
                            secondId,
                            Index.unpackId(destReverseKeys[f3]),
                            basePrice + f3Price,
                            destReverseArr[f3] - firstDep
                    );

                    int refreshed = sink.worstPrice();
                    if (refreshed < worstPrice) {
                        worstPrice = refreshed;
                        int tightened = worstPrice - basePrice;
                        if (tightened < maxF3Price) {
                            maxF3Price = tightened;
                            if (maxF3Price < 10) {
                                break;
                            }
                        }
                    }
                }
            }
        }

        return found;
    }
}