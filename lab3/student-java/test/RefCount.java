import lab3.Schedule;
import lab3.stage1.ScheduleIndex;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Эталонный счёт: последнее плечо берём из структуры, отфильтрованной по пункту назначения (b -> toId).
 * Быстро (для каждого f1 — один бинарный поиск), поэтому пригоден для проверки правил и подсчёта.
 */
public class RefCount {
    public static void main(String[] args) throws Exception {
        Schedule sch = Schedule.open(Path.of(args[0]));
        ScheduleIndex idx = ScheduleIndex.build(sch);
        int fromId = sch.airportId(args[1]);
        int toId = sch.airportId(args[2]);
        int day = Integer.parseInt(args[3]);

        int n = sch.nFlights;
        List<Integer>[] deps = new List[sch.nAirports];
        for (int i = 0; i < sch.nAirports; i++) deps[i] = new ArrayList<>();
        for (int f = 0; f < n; f++) {
            if (sch.to(f) == toId) deps[sch.from(f)].add(sch.dep(f));
        }
        for (int i = 0; i < sch.nAirports; i++) Collections.sort(deps[i]);

        long c1 = 0, c2 = 0, c3 = 0;
        boolean[] visited = new boolean[sch.nAirports];
        visited[fromId] = true;

        int lo = idx.windowStart(fromId, day * 1440);
        int hi = idx.windowEnd(fromId, (day + 1) * 1440 - 1);
        for (int p = lo; p < hi; p++) {
            int f0 = idx.flightIdAt(p);
            int a = idx.toOf(f0);
            if (a == toId) { c1++; continue; }
            if (visited[a]) continue;
            visited[a] = true;
            int arr0 = idx.arrOf(f0);
            for (int q = idx.windowStart(a, arr0 + 60); q < idx.windowEnd(a, arr0 + 360); q++) {
                int f1 = idx.flightIdAt(q);
                int b = idx.toOf(f1);
                if (visited[b]) continue;
                if (b == toId) { c2++; continue; }
                int arr1 = idx.arrOf(f1);
                c3 += countIn(deps[b], arr1 + 60, arr1 + 360);
            }
            visited[a] = false;
        }
        System.out.println("c1=" + c1 + " c2=" + c2 + " c3=" + c3 + " total=" + (c1 + c2 + c3));
    }

    static long countIn(List<Integer> sortedDeps, int tmin, int tmax) {
        return lowerBound(sortedDeps, tmax + 1) - lowerBound(sortedDeps, tmin);
    }

    static int lowerBound(List<Integer> a, int v) {
        int l = 0, r = a.size();
        while (l < r) { int m = (l + r) >>> 1; if (a.get(m) < v) l = m + 1; else r = m; }
        return l;
    }
}
