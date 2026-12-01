package lab3.stage1.parallel1;

import lab3.stage1.ScheduleIndex;
import lab3.stage1.TopList;

public class RouteChunk implements Runnable {
    private static final int MIN_LAYOVER = 60;   // минимальная пересадка, минут
    private static final int MAX_LAYOVER = 360;  // максимальная пересадка, минут


    private final ScheduleIndex index;
    private final int fromId;
    private final int toId;
    private final int posLo;        // диапазон позиций первых рейсов в byFrom
    private final int posHi;        // диапазон позиций первых рейсов в byFrom
    private boolean[] visited;
    private long count;
    private long work;   // число просмотренных кандидатов (для отчёта «работа по потокам»)

    public TopList top() {
        return top10;
    }

    private final TopList top10 = new TopList(10);

    public RouteChunk(ScheduleIndex index, int fromId, int toId, int posLo, int posHi) {
        this.index = index;
        this.fromId = fromId;
        this.toId = toId;
        this.posLo = posLo;
        this.posHi = posHi;

        this.visited = new boolean[index.schedule().nAirports];
        this.visited[fromId] = true;
    }

    public void run() {
        for (int pos = posLo; pos < posHi; pos++) {
            work++;
            int flightId = index.flightIdAt(pos);
            int destination = index.toOf(flightId);

            if (visited[destination]) continue;
            if (destination == toId) {          // маршрут из 1 рейса
                count++;
                top10.add(index.priceOf(flightId), index.arrOf(flightId) - index.depAt(pos), flightId, -1, -1);
                continue;
            }

            visited[destination] = true;
            count += searchFromSecondLeg(destination, index.arrOf(flightId), flightId, index.depAt(pos));
            visited[destination] = false;
        }
    }

    /**
     * Плечо 2: перебирает рейсы A -> B и прибавляет маршруты, идущие дальше в TO.
     */
    private long searchFromSecondLeg(int a, int arrivalAtA, int flightIdA, int firstDep) {
        long count = 0;
        int from = arrivalAtA + MIN_LAYOVER;
        int to = arrivalAtA + MAX_LAYOVER;
        for (int pos = index.windowStart(a, from); pos < index.windowEnd(a, to); pos++) {
            work++;
            int flightId = index.flightIdAt(pos);
            int destinationB = index.toOf(flightId);

            if (visited[destinationB]) continue;
            if (destinationB == toId) {          // маршрут из 2 рейсов
                count++;
                top10.add(
                        index.priceOf(flightIdA) + index.priceOf(flightId),
                        index.arrOf(flightId) - firstDep,
                        flightIdA,
                        flightId, -1
                );
                continue;
            }

            count += countThirdLeg(destinationB, index.arrOf(flightId), flightIdA, flightId, firstDep);
        }
        return count;
    }

    /**
     * Плечо 3: число рейсов B -> TO с пересадкой в диапазоне [arr + 60, arr + 360].
     */
    private long countThirdLeg(int b, int arrivalAtB, int flightIdA, int flightIdB, int firstDep) {
        int start = index.pairWindowStart(b, toId, arrivalAtB + MIN_LAYOVER);
        int end = index.pairWindowEnd(b, toId, arrivalAtB + MAX_LAYOVER);

        for (int pos = start; pos < end; pos++) {
            work++;
            int flightId = index.pairFlightIdAt(pos);
            top10.add(
                    index.priceOf(flightIdA) + index.priceOf(flightIdB) + index.priceOf(flightId),
                    index.arrOf(flightId) - firstDep,
                    flightIdA,
                    flightIdB,
                    flightId);
        }

        return end - start;
    }

    public long getCount() {
        return count;
    }

    /** Сколько кандидатов (рейсов) просмотрено — мера выполненной работы. */
    public long getWork() {
        return work;
    }
}
