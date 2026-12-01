import lab3.Schedule;
import lab3.stage1.ScheduleIndex;

import java.nio.file.Path;

/** Проверяет, что индекс отсортирован по (from, dep, flightId) — не убывает. */
public class IndexOrderTest {
    public static void main(String[] args) throws Exception {
        Schedule schedule = Schedule.open(Path.of(args.length > 0 ? args[0] : "../data/schedule.bin"));
        ScheduleIndex index = ScheduleIndex.build(schedule);

        int n = index.nFlights();
        int fails = 0;
        int prevFrom = -1, prevDep = -1, prevId = -1;
        for (int pos = 0; pos < n; pos++) {
            int from = index.fromAt(pos), dep = index.depAt(pos), id = index.flightIdAt(pos);
            if (less(from, dep, id, prevFrom, prevDep, prevId)) {
                if (fails < 5) System.out.printf("  порядок нарушен в позиции %d%n", pos);
                fails++;
            }
            prevFrom = from; prevDep = dep; prevId = id;
        }
        System.out.println(fails == 0 ? "IndexOrderTest: OK" : "IndexOrderTest: FAIL (" + fails + " breaks)");
        if (fails != 0) System.exit(1);
    }

    private static boolean less(int f1, int d1, int i1, int f2, int d2, int i2) {
        if (f1 != f2) return f1 < f2;
        if (d1 != d2) return d1 < d2;
        return i1 < i2;
    }
}
