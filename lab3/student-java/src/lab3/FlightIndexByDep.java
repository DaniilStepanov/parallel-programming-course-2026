package lab3;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;

public class FlightIndexByDep {
    private long[][] byFrom;
    private Schedule schedule;

    public FlightIndexByDep(Schedule schedule) {
        this.schedule = schedule;
    }

    public void createIndex() {
        int[] counts = new int[schedule.nAirports];
        for (int id = 0; id < schedule.nFlights; id++) {
            counts[schedule.from(id)]++;
        }

        byFrom = new long[schedule.nAirports][];
        for (int airport = 0; airport < byFrom.length; airport++) {
            byFrom[airport] = new long[counts[airport]];
        }

        int[] positions = new int[schedule.nAirports];

        for (int id = 0; id < schedule.nFlights; id++) {
            int airport = schedule.from(id);

            // время вылета и номер рейса
            long val = ((long) schedule.dep(id) << 32) | (id & 0xFFFF_FFFFL);

            byFrom[airport][positions[airport]++] = val;
        }

        for (long[] flights : byFrom) {
            Arrays.sort(flights);
        }
    }

    /*
        возвращает поизицию первого рейса, у которого вылет НЕ раньше заданной минуты
     */
    public int lowerBound(long[] flights, int minute) {
        long key = (long) minute << 32;
        int left = 0;
        int right = flights.length;

        while (left < right) {
            int mid = left + (right - left) / 2;

            if (flights[mid] < key) {
                left = mid + 1;
            } else {
                right = mid;
            }
        }

        return left;
    }

    public long[] departures(int airport) {
        return byFrom[airport];
    }
}
