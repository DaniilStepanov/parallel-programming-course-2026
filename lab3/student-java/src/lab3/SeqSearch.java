package lab3;

import java.util.*;

public class SeqSearch {
    public record Route(long price, int duration, int[] flightIds) {
    }

    public record Range(int begin, int end) {
        public int size() {
            return end - begin;
        }
    }

    public Range firstFlights(int from, int day) {
        long[] flights = index.departures(from);

        return new Range(
                index.lowerBound(flights, day * 1440),
                index.lowerBound(flights, (day + 1) * 1440));
    }


    public record Result(long count, List<Route> top) {
        public static Result merge(Collection<Result> results) {
            long count = 0;
            List<Route> candidates = new ArrayList<>();

            for (Result result : results) {
                count += result.count();
                candidates.addAll(result.top());
            }

            candidates.sort(ORDER);

            int size = Math.min(10, candidates.size());
            return new Result(
                    count,
                    List.copyOf(candidates.subList(0, size)));
        }
    }


    public static final Comparator<Route> ORDER =
            Comparator.comparingLong(Route::price)
                    .thenComparingInt(Route::duration)
                    .thenComparing(Route::flightIds, Arrays::compare);
    private final Schedule schedule;
    private final FlightIndexByDep index;

    public SeqSearch(Schedule schedule, FlightIndexByDep index) {
        this.schedule = schedule;
        this.index = index;
    }

    public Result search(int from, int to, int day) {
        State state = new State(to, schedule.nAirports);
        state.visited[from] = true;

        walk(state, from,
                day * 1440, (day + 1) * 1440,
                0, 0, 0L);

        List<Route> routes = new ArrayList<>(state.top);
        routes.sort(ORDER);

        return new Result(state.count, List.copyOf(routes));
    }

    public Result searchRange(int from, int to, int begin, int end) {
        State state = new State(to, schedule.nAirports);
        state.visited[from] = true;

        long[] flights = index.departures(from);

        for (int i = begin; i < end; i++) {
            int id = (int) flights[i];
            int next = schedule.to(id);

            if (state.visited[next]) {
                continue;
            }

            state.path[0] = id;

            int start = schedule.dep(id);
            int arrival = schedule.arr(id);
            long price = schedule.price(id);

            if (next == to) {
                state.accept(price, arrival - start, 1);
            } else {
                state.visited[next] = true;

                walk(state, next, arrival + 60, arrival + 361,
                        1, start, price);

                state.visited[next] = false;
            }
        }
        List<Route> routes = new ArrayList<>(state.top);
        routes.sort(ORDER);
        return new Result(state.count, List.copyOf(routes));
    }

    private void walk(
            State state,
            int airport,
            int minDeparture,
            int maxDeparture,
            int depth,
            int firstDeparure,
            long totalPrice
    ) {
        long[] flights = index.departures(airport);
        int begin = index.lowerBound(flights, minDeparture);
        int end = index.lowerBound(flights, maxDeparture);

        for (int i = begin; i < end; i++) {
            int id = (int) flights[i];
            int next = schedule.to(id);

            if (state.visited[next]) {
                continue;
            }

            if (depth == 2 && next != state.target) {
                continue;
            }

            state.path[depth] = id;

            int start = depth == 0
                    ? schedule.dep(id)
                    : firstDeparure;
            int arrival = schedule.arr(id);
            long price = totalPrice + schedule.price(id);

            if (next == state.target) {
                state.accept(price, arrival - start, depth + 1);
            } else if (depth < 2) {
                state.visited[next] = true;

                walk(state, next, arrival + 60, arrival + 361,
                        depth + 1, start, price);

                state.visited[next] = false;
            }
        }
    }


    public static final class State {
        final int target;
        final boolean[] visited;
        final int[] path = new int[3];

        final PriorityQueue<Route> top = new PriorityQueue<>(10, ORDER.reversed());
        long count;

        State(int target, int airportCount) {
            this.target = target;
            this.visited = new boolean[airportCount];
        }

        void accept(long price, int duration, int length) {
            count++;

            if (top.size() == 10) {
                Route worst = top.peek();

                int cmp = Long.compare(price, worst.price());
                if (cmp == 0) {
                    cmp = Integer.compare(duration, worst.duration());
                }
                if (cmp == 0) {
                    cmp = Arrays.compare(
                            path, 0, length,
                            worst.flightIds(), 0, worst.flightIds().length);
                }

                if (cmp >= 0) {
                    return;
                }
                top.poll();
            }

            top.add(new Route(
                    price, duration, Arrays.copyOf(path, length)));
        }

    }
}
