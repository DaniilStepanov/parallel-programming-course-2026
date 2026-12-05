package lab3.stage1;

import lab3.Schedule;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Sequential solver: single-threaded search over routes of 1 to 3 consecutive flights. This is the correctness
 * baseline for all parallel solvers.
 * <p>
 * The third leg is resolved through the reverse index instead of scanning a whole hub, and candidate routes
 * are pruned against the current worst price held in the top-K. The current worst price is kept in a local
 * (rather than queried per candidate) and hot array references are cached into locals so each flight costs a
 * couple of array loads instead of method + 2-level deref chains.
 */
public final class SequentialQuerySolver implements QuerySolver {
    private static final int MINUTES_PER_DAY = 1440;
    private static final int MIN_TRANSFER_MINUTES = 60;
    private static final int MAX_TRANSFER_MINUTES = 360;
    private static final int CAPACITY = 10;

    private final Schedule schedule;
    private final Index index;

    public SequentialQuerySolver(Schedule schedule, Index index) {
        this.schedule = schedule;
        this.index = index;
    }

    @Override
    public QuerySolver.QueryResult solve(Query query) {
        int originAirport = query.fromId() >= 0 ? query.fromId() : this.schedule.airportId(query.from());
        int destinationAirport = query.toId() >= 0 ? query.toId() : this.schedule.airportId(query.to());
        if (originAirport < 0 || destinationAirport < 0) {
            throw new IllegalArgumentException("unknown airport in query " + query);
        }

        TopK topK = new TopK();
        long count = 0;

        int firstAllowedDeparture = query.day() * MINUTES_PER_DAY;
        int lastAllowedDeparture = firstAllowedDeparture + MINUTES_PER_DAY - 1;

        long[] originKeys = this.index.directKeysOf(originAirport);
        int[] originArr = this.index.directArrOf(originAirport);
        int[] originPrice = this.index.directPriceOf(originAirport);
        int[] originTo = this.index.directToOf(originAirport);

        long originRange = this.index.directRange(originAirport, firstAllowedDeparture, lastAllowedDeparture);
        for (int f1 = Index.rangeFrom(originRange); f1 < Index.rangeTo(originRange); f1++) {
            int firstTo = originTo[f1];
            int firstDep = (int) ((originKeys[f1] >>> 25) & 0xFFFFFFL);
            int firstArr = originArr[f1];
            int firstPrice = originPrice[f1];
            int firstId = Index.unpackId(originKeys[f1]);

            if (firstTo == destinationAirport) {
                count++;
                topK.offer(firstId, -1, -1, firstPrice, firstArr - firstDep);
                continue;
            }

            long secondRange = this.index.directRange(
                    firstTo, firstArr + MIN_TRANSFER_MINUTES, firstArr + MAX_TRANSFER_MINUTES);
            count += this.searchSecondRange(
                    topK, originAirport, destinationAirport, firstDep, firstPrice, firstId,
                    firstTo, Index.rangeFrom(secondRange), Index.rangeTo(secondRange));
        }

        return new QuerySolver.QueryResult(count, topK.sorted());
    }

    private long searchSecondRange(
            TopK topK, int fromAirport, int destinationAirport, int firstDep, int firstPrice, int firstId,
            int secondAirport, int f2Start, int f2End) {
        long found = 0L;
        int worstPrice = topK.worstPrice();

        long[] secondKeys = this.index.directKeysOf(secondAirport);
        int[] secondArr = this.index.directArrOf(secondAirport);
        int[] secondPrice = this.index.directPriceOf(secondAirport);
        int[] secondTo = this.index.directToOf(secondAirport);

        long[] destReverseKeys = this.index.reverseKeysOf(destinationAirport);
        int[] destReverseArr = this.index.reverseArrOf(destinationAirport);
        int[] destReversePrice = this.index.reversePriceOf(destinationAirport);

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
                topK.offer(firstId, secondId, -1, basePrice, secondArrival - firstDep);
                int tightened = topK.worstPrice();
                if (tightened < worstPrice) {
                    worstPrice = tightened;
                }
                continue;
            }

            long thirdRange = this.index.reverseRange(
                    destinationAirport, secondToAirport, secondArrival + MIN_TRANSFER_MINUTES,
                    secondArrival + MAX_TRANSFER_MINUTES);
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
                    topK.offer(firstId, secondId, Index.unpackId(destReverseKeys[f3]),
                            basePrice + f3Price, destReverseArr[f3] - firstDep);

                    int refreshedWorst = topK.worstPrice();
                    if (refreshedWorst < worstPrice) {
                        worstPrice = refreshedWorst;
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

    /** Fixed-size holder for the ten cheapest routes; exposes the current worst price for pruning. */
    private static final class TopK {
        private final Route[] top = new Route[CAPACITY];
        private int size = 0;
        private int worstIndex = 0;

        /** Worst price among the kept routes, or {@code Integer.MAX_VALUE} while not yet full. */
        int worstPrice() {
            return this.size == CAPACITY ? this.top[this.worstIndex].price : Integer.MAX_VALUE;
        }

        void offer(int flightId1, int flightId2, int flightId3, int price, int travelMinutes) {
            if (this.size == CAPACITY && price > this.top[this.worstIndex].price) {
                return;
            }
            Route route = new Route(price, travelMinutes, flightId1, flightId2, flightId3);
            if (this.size < CAPACITY) {
                this.top[this.size++] = route;
                if (this.size == CAPACITY) {
                    this.recalculateWorst();
                }
            } else if (route.compareTo(this.top[this.worstIndex]) < 0) {
                this.top[this.worstIndex] = route;
                this.recalculateWorst();
            }
        }

        List<QuerySolver.RouteRes> sorted() {
            Route[] copy = Arrays.copyOf(this.top, this.size);
            Arrays.sort(copy);
            List<QuerySolver.RouteRes> result = new ArrayList<>(copy.length);
            for (Route route : copy) {
                result.add(route.toResult());
            }
            return result;
        }

        private void recalculateWorst() {
            int worstIndex = 0;
            for (int i = 1; i < this.size; i++) {
                if (this.top[i].compareTo(this.top[worstIndex]) > 0) {
                    worstIndex = i;
                }
            }
            this.worstIndex = worstIndex;
        }
    }

    /**
     * One route in the bounded top-K: total price, total travel minutes, and up to three flight ids
     * (unused trailing ids are -1). Orders by price, travel time, then flight ids, shorter first.
     */
    private record Route(int price, int travelMinutes, int flightId1, int flightId2, int flightId3)
            implements Comparable<Route> {

        @Override
        public int compareTo(Route other) {
            if (this.price != other.price) {
                return Integer.compare(this.price, other.price);
            }
            if (this.travelMinutes != other.travelMinutes) {
                return Integer.compare(this.travelMinutes, other.travelMinutes);
            }
            if (this.flightId1 != other.flightId1) {
                return Integer.compare(this.flightId1, other.flightId1);
            }
            if (this.flightId2 != other.flightId2) {
                return Integer.compare(this.flightId2, other.flightId2);
            }
            return Integer.compare(this.flightId3, other.flightId3);
        }

        QuerySolver.RouteRes toResult() {
            int length = this.flightId3 >= 0 ? 3 : (this.flightId2 >= 0 ? 2 : 1);
            int[] ids = new int[length];
            ids[0] = this.flightId1;
            if (length > 1) {
                ids[1] = this.flightId2;
            }
            if (length > 2) {
                ids[2] = this.flightId3;
            }
            return new QuerySolver.RouteRes(this.price, this.travelMinutes, ids);
        }
    }
}