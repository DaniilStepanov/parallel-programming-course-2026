import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class StudentWorker {
    private record Order(String id, String category, long amount, String status) {}

    static int partition(String category, int partitions) {
        return Math.floorMod(category.hashCode(), partitions);
    }

    private static Order parse(String row) {
        String[] fields = row.split(",", -1);
        if (fields.length != 4 || fields[0].isBlank() || fields[1].isBlank()) {
            return null;
        }

        String amount = fields[2];
        if (amount.isEmpty() || !amount.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }

        String status = fields[3];
        if (!status.equals("PAID") && !status.equals("PENDING") && !status.equals("CANCELLED")) {
            return null;
        }

        try {
            return new Order(fields[0], fields[1], Long.parseLong(amount), status);
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    static void map(Broker.Chunk chunk, int partitions, int level, Broker broker) throws IOException {
        Map<String, Long> sums = new HashMap<>();
        for (String row : chunk.rows()) {
            Order order = parse(row);
            if (order == null) {
                broker.dlq(row);
                continue;
            }
            if (!order.status().equals("PAID")) {
                continue;
            }

            String category = order.category();
            if (level == 1) {
                broker.append(partition(category, partitions), order.id(), category, order.amount());
            } else {
                sums.merge(category, order.amount(), Long::sum);
            }
        }

        for (var entry : sums.entrySet()) {
            String category = entry.getKey();
            String key = chunk.id() + ":" + category;
            broker.append(partition(category, partitions), key, category, entry.getValue());
        }
        broker.ack(chunk.tag());
    }

    static void reduce(int partition, int level, Broker broker) throws IOException, InterruptedException {
        Map<String, Long> totals = new HashMap<>();
        Set<String> seen = new HashSet<>();
        int offset = broker.offset(partition);
        while (true) {
            Broker.Batch batch = broker.read(partition, offset, 256);
            if (batch.state() == Broker.State.EOF) {
                break;
            }
            if (batch.state() == Broker.State.WAIT) {
                Thread.sleep(5);
                continue;
            }

            for (Broker.Record record : batch.records()) {
                if (level < 4 || seen.add(record.key())) {
                    totals.merge(record.category(), record.value(), Long::sum);
                }
                offset = record.offset() + 1;
            }
            broker.commit(partition, offset);
        }

        for (var entry : totals.entrySet()) {
            if (entry.getValue() != 0) {
                broker.result(partition, entry.getKey(), entry.getValue());
            }
        }
    }
}
