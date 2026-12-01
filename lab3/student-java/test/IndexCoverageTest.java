import lab3.Schedule;
import lab3.stage1.ScheduleIndex;

import java.nio.file.Path;

/** Проверяет, что start[] покрывает все рейсы и группирует их по аэропорту, внутри — по dep. */
public class IndexCoverageTest {
    public static void main(String[] args) throws Exception {
        Schedule schedule = Schedule.open(Path.of(args.length > 0 ? args[0] : "../data/schedule.bin"));
        ScheduleIndex index = ScheduleIndex.build(schedule);

        int total = 0;
        int fails = 0;
        for (int a = 0; a < schedule.nAirports; a++) {
            int lo = index.airportStart(a), hi = index.airportEnd(a);
            total += hi - lo;
            int prevDep = Integer.MIN_VALUE;
            for (int pos = lo; pos < hi; pos++) {
                if (index.fromAt(pos) != a) {
                    if (fails < 5) System.out.printf("  аэропорт %d: в позиции %d from=%d%n", a, pos, index.fromAt(pos));
                    fails++;
                }
                if (index.depAt(pos) < prevDep) {
                    if (fails < 5) System.out.printf("  аэропорт %d: dep не отсортирован в позиции %d%n", a, pos);
                    fails++;
                }
                prevDep = index.depAt(pos);
            }
        }
        if (total != index.nFlights()) {
            System.out.printf("  суммарно %d != nFlights %d%n", total, index.nFlights());
            fails++;
        }
        System.out.println(fails == 0 ? "IndexCoverageTest: OK" : "IndexCoverageTest: FAIL (" + fails + ")");
        if (fails != 0) System.exit(1);
    }
}
