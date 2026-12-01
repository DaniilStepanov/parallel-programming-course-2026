package lab3.stage1;

/**
 * Поиск всех маршрутов для одного запроса (этап 1, последовательная версия).
 *
 * <p>Маршрут — от 1 до 3 рейсов. Разбираем по «плечам», пока не попадём в пункт назначения TO:
 * <ol>
 *   <li>плечо 1: {@code FROM -> A}, вылет первого рейса в день D;</li>
 *   <li>плечо 2: {@code A -> B}, пересадка в диапазоне {@code [arr + 60, arr + 360]};</li>
 *   <li>плечо 3: {@code B -> TO}, та же пересадка.</li>
 * </ol>
 * Маршрут заканчивается, как только очередное плечо приводит в TO. Аэропорты не повторяются
 * (включая FROM и TO).
 *
 * <p>Первые два плеча перебираем по индексу {@code (from, dep)}. Последнее плечо — по индексу
 * {@code (from, to, dep)}: так мы не сканируем всё окно хаба, а сразу берём рейсы, летящие в TO.
 */
public class RouteSolver {
    private static final int MIN_LAYOVER = 60;   // минимальная пересадка, минут
    private static final int MAX_LAYOVER = 360;  // максимальная пересадка, минут

    private final ScheduleIndex index;
    private final int fromId;
    private final int toId;
    private final int firstDayStart;
    private final int firstDayEnd;
    private final TopList top10 = new TopList(10);

    public RouteSolver(ScheduleIndex index, Query query) {
        this.index = index;
        this.fromId = index.schedule().airportId(query.from());
        this.toId = index.schedule().airportId(query.to());
        this.firstDayStart = query.day() * 1440;
        this.firstDayEnd = firstDayStart + 1439;   // последняя минута дня D
    }

    public SearchResult solve() {
        boolean[] visited = new boolean[index.schedule().nAirports];
        visited[fromId] = true;
        long count = searchFromFirstLeg(visited);
        return new SearchResult(count, top10.toLines());
    }

    /**
     * Плечо 1: перебирает рейсы FROM -> A и суммирует маршруты, начинающиеся с каждого.
     */
    private long searchFromFirstLeg(boolean[] visited) {
        long count = 0;
        for (int pos = index.windowStart(fromId, firstDayStart); pos < index.windowEnd(fromId, firstDayEnd); pos++) {
            int flightId = index.flightIdAt(pos);
            int destinationA = index.toOf(flightId);

            if (visited[destinationA]) continue;
            if (destinationA == toId) {          // маршрут из 1 рейса
                count++;
                top10.add(index.priceOf(flightId), index.arrOf(flightId) - index.depAt(pos), flightId, -1, -1);
                continue;
            }

            visited[destinationA] = true;
            count += searchFromSecondLeg(destinationA, index.arrOf(flightId), visited, flightId, index.depAt(pos));
            visited[destinationA] = false;
        }
        return count;
    }

    /**
     * Плечо 2: перебирает рейсы A -> B и прибавляет маршруты, идущие дальше в TO.
     */
    private long searchFromSecondLeg(int a, int arrivalAtA, boolean[] visited, int flightIdA, int firstDep) {
        long count = 0;
        int from = arrivalAtA + MIN_LAYOVER;
        int to = arrivalAtA + MAX_LAYOVER;
        for (int pos = index.windowStart(a, from); pos < index.windowEnd(a, to); pos++) {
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
}
