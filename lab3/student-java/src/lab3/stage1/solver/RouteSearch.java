package lab3.stage1.solver;

import lab3.stage1.Index;

final class RouteSearch {

    static final int MINUTES_PER_DAY = 1440;
    static final int MIN_TRANSFER_MINUTES = 60;
    static final int MAX_TRANSFER_MINUTES = 360;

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

    static long secondLegRange(Index index, int originAirport, int f1) {
        int firstTo = index.directToOf(originAirport)[f1];
        int firstArr = index.directArrOf(originAirport)[f1];
        return index.directRange(
                firstTo, firstArr + RouteSearch.MIN_TRANSFER_MINUTES, firstArr + RouteSearch.MAX_TRANSFER_MINUTES);
    }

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
