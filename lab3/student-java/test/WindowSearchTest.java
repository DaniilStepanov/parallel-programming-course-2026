import lab3.Schedule;
import lab3.stage1.ScheduleIndex;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Сверяет поиск окна из индекса с наивным перебором всех рейсов. */
public class WindowSearchTest {
    public static void main(String[] args) throws Exception {
        Schedule schedule = Schedule.open(Path.of(args.length > 0 ? args[0] : "../data/schedule.bin"));
        ScheduleIndex index = ScheduleIndex.build(schedule);

        String[] codes = {"CDG", "IST", "FRA", "AMS"};
        int[][] windows = {{0, 1439}, {3000, 4000}, {6000, 6000}, {0, 20000}};
        int fails = 0;
        for (String code : codes) {
            int a = schedule.airportId(code);
            if (a < 0) { System.out.println("  нет аэропорта " + code); continue; }

            // наивно: собрать все рейсы этого аэропорта один раз
            List<int[]> flights = new ArrayList<>();
            for (int id = 0; id < schedule.nFlights; id++) {
                if (schedule.from(id) == a) flights.add(new int[]{schedule.dep(id), id});
            }

            for (int[] w : windows) {
                List<Integer> naive = new ArrayList<>();
                for (int[] f : flights) if (f[0] >= w[0] && f[0] <= w[1]) naive.add(f[1]);

                List<Integer> fromIdx = new ArrayList<>();
                for (int pos = index.windowStart(a, w[0]); pos < index.windowEnd(a, w[1]); pos++) {
                    fromIdx.add(index.flightIdAt(pos));
                }

                Collections.sort(naive);
                Collections.sort(fromIdx);
                if (!naive.equals(fromIdx)) {
                    System.out.printf("  %s [%d,%d]: index=%d, naive=%d%n", code, w[0], w[1], fromIdx.size(), naive.size());
                    fails++;
                }
            }
        }
        System.out.println(fails == 0 ? "WindowSearchTest: OK" : "WindowSearchTest: FAIL (" + fails + ")");
        if (fails != 0) System.exit(1);
    }
}
