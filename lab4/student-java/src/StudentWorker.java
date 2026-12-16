import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class StudentWorker {
    static int partition(String category, int partitions) {
        return ((category.hashCode() % partitions) + partitions) % partitions;
    }

    static void map(Broker.Chunk chunk, int partitions, int level, Broker broker) throws Exception {
        Map<String, Long> totals = new HashMap<>();
        for (String rawRow : chunk.rows()) {
            Order order;
            try {
                order = Order.parse(rawRow);
            } catch (IllegalArgumentException ex) {
                broker.dlq(rawRow);
                continue;
            }
            if (!"PAID".equals(order.status)) {
                continue;
            }
            if (level == 1) {
                int partition = partition(order.category, partitions);
                broker.append(partition, order.id, order.category, order.amount);
            } else {
                totals.merge(order.category, order.amount, Long::sum);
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
        Set<String> processedKeys = new HashSet<>();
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
                if (level != 4 || processedKeys.add(record.key())) {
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

    private record Order(String id, String category, long amount, String status) {
        static Order parse(String row) {
            var parsed = row.split(",", -1);
            if (parsed.length != 4) {
                throw new IllegalArgumentException("Ожидалось четыре поля заказа");
            }
            String id = parsed[0];
            String category = parsed[1];
            String amount = parsed[2];
            String status = parsed[3];

            if (id.isBlank() || category.isBlank()) {
                throw new IllegalArgumentException("Не указан номер заказа или категория");
            }
            if (amount.isEmpty() || !amount.chars().allMatch(c -> c >= '0' && c <= '9')) {
                throw new IllegalArgumentException("Сумма должна состоять из цифр");
            }
            if (!status.equals("PAID") && !status.equals("PENDING") && !status.equals("CANCELLED")) {
                throw new IllegalArgumentException("Неизвестный статус заказа");
            }
            return new Order(id, category, Long.parseLong(amount), status);
        }
    }
}
