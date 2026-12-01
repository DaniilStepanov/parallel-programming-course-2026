import lab3.Schedule;
import lab3.stage1.ScheduleIndex;

import java.nio.file.Path;

/** Проверяет, что упаковка/распаковка ключа согласована с расписанием (round-trip). */
public class IndexRoundTripTest {
    public static void main(String[] args) throws Exception {
        Schedule schedule = Schedule.open(Path.of(args.length > 0 ? args[0] : "../data/schedule.bin"));
        ScheduleIndex index = ScheduleIndex.build(schedule);

        int n = schedule.nFlights;
        int[] ids = {0, 1, 2, n / 2, n - 2, n - 1};
        int fails = 0;
        for (int id : ids) {
            long key = index.pack(id);
            fails += check("flightId(" + id + ")", id, index.flightIdOf(key));
            fails += check("from(" + id + ")", schedule.from(id), index.fromOf(key));
            fails += check("dep(" + id + ")", schedule.dep(id), index.depOf(key));
        }
        System.out.println(fails == 0 ? "IndexRoundTripTest: OK (" + ids.length + " ids)"
                : "IndexRoundTripTest: FAIL (" + fails + " mismatches)");
        if (fails != 0) System.exit(1);
    }

    private static int check(String name, int expected, int actual) {
        if (expected == actual) return 0;
        System.out.printf("  %s: expected %d, got %d%n", name, expected, actual);
        return 1;
    }
}
