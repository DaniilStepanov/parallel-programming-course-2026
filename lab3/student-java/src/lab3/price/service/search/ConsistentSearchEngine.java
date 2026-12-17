package lab3.price.service.search;

import lab3.Schedule;

import java.util.Objects;
import java.util.function.LongConsumer;

public class ConsistentSearchEngine implements AutoCloseable {

    private LongConsumer work;

    public void recordWork(LongConsumer work) {
        this.work = work;
    }

    protected final Schedule schedule;
    protected final FlightIndex index;

    public ConsistentSearchEngine(Schedule schedule, FlightIndex index) {
        this.schedule = Objects.requireNonNull(schedule, "schedule");
        this.index = Objects.requireNonNull(index, "index");
    }

    public SearchResult findRelevantedTrips(String fromAirport, String toAirport, int dayStart) {
        SearchRequest request = request(fromAirport, toAirport, dayStart);
        return searchRange(request, request.begin(), request.end()).finish(schedule);
    }

    protected SearchRequest request(String fromAirport, String toAirport, int day) {
        int from = schedule.airportId(fromAirport);
        int to = schedule.airportId(toAirport);
        if (from < 0 || to < 0) {
            throw new IllegalArgumentException("Unknown airport: " + fromAirport + " or " + toAirport);
        }
        if (day < 0 || day > 6) {
            throw new IllegalArgumentException("Day must be between 0 and 6: " + day);
        }
        int begin = index.airportLowerBound(from, (long) day * 1440);
        int end = index.airportLowerBound(from, ((long) day + 1) * 1440);
        return new SearchRequest(from, to, begin, end);
    }

    protected SearchAccumulator searchRange(SearchRequest request, int begin, int end) {
        SearchAccumulator result = new SearchAccumulator();
        if (request.from() == request.to()) {
            return result;
        }

        for (int position = begin; position < end; position++) {
            if (Thread.currentThread().isInterrupted()) {
                throw new java.util.concurrent.CancellationException("Search interrupted");
            }
            int first = index.airportFlightId(position);
            int firstTo = schedule.to(first);
            if (firstTo == request.from()) {
                continue;
            }
            long firstPrice = schedule.price(first);
            int departure = schedule.dep(first);
            int firstArrival = schedule.arr(first);
            if (firstTo == request.to()) {
                result.addCount(1);
                result.offer(firstPrice, (long) firstArrival - departure, first, -1, -1);
                continue;
            }

            int secondBegin = index.airportLowerBound(firstTo, (long) firstArrival + 60);
            int secondEnd = index.airportLowerBound(firstTo, (long) firstArrival + 361);
            for (int i = secondBegin; i < secondEnd; i++) {
                int second = index.airportFlightId(i);
                int secondTo = schedule.to(second);
                if (secondTo == request.from() || secondTo == firstTo) {
                    continue;
                }
                long secondPrice = firstPrice + schedule.price(second);
                int secondArrival = schedule.arr(second);
                if (secondTo == request.to()) {
                    result.addCount(1);
                    result.offer(secondPrice, (long) secondArrival - departure, first, second, -1);
                    continue;
                }

                int thirdBegin = index.pairLowerBound(secondTo, request.to(), (long) secondArrival + 60);
                int thirdEnd = index.pairLowerBound(secondTo, request.to(), (long) secondArrival + 361);
                result.addCount((long) thirdEnd - thirdBegin);
                for (int j = thirdBegin; j < thirdEnd; j++) {
                    int third = index.pairFlightId(j);
                    result.offer(secondPrice + schedule.price(third),
                            (long) schedule.arr(third) - departure, first, second, third);
                }
            }
        }
        if (work != null) work.accept(result.count());
        return result;
    }

    protected record SearchRequest(int from, int to, int begin, int end) {}

    @Override
    public void close() {}
}
