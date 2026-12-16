import java.util.HashMap;
import java.util.Map;

final class StudentWorker {
    static int partition(String category, int partitions) {
        return ((category.hashCode() % partitions) + partitions) % partitions;
    }

    static void map(Broker.Chunk chunk, int partitions, int level, Broker broker) throws Exception {
        Map<String, Long> totals = new HashMap<>();
        for (String rawRow : chunk.rows()) {
            var row = handle(rawRow);
            if (!"PAID".equals(row.status)) {
                continue;
            }
            if (level == 1) {
                int partition = partition(row.category, partitions);
                broker.append(partition, row.order, row.category, row.amount);
            } else {
                totals.merge(row.category, row.amount, Long::sum);
            }
        }
        for (var entry : totals.entrySet()) {
            String category = entry.getKey();
            String key = chunk.id() + ":" + category;
            broker.append(partition(category, partitions), key, category, entry.getValue());
        }
        broker.ack(chunk.tag());
    }

    static void reduce(int partition, int level, Broker broker) throws Exception {
        Map<String, Long> totals = new HashMap<>();
        int offset = broker.offset(partition);
        while (true) {
            Broker.Batch batch = broker.read(partition, offset, 64);
            if (batch.state().equals(Broker.State.EOF)) {
                break;
            }
            if (batch.state().equals(Broker.State.WAIT)) {
                Thread.sleep(10);
                continue;
            }
            for (var record : batch.records()) {
                totals.merge(record.category(), record.value(), Long::sum);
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

    private static Parsed handle(String row) {
        var parsed = row.split(",");
        return new Parsed(parsed[0], parsed[1], Long.parseLong(parsed[2]), parsed[3]);
    }

    private record Parsed(String order, String category, long amount, String status) {}
}
