package lab3.stage2;

import lab3.AirlineClient;
import lab3.Kit;
import lab3.PriceKey;
import lab3.PriceResult;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Общий для всех поисков одного агрегатора доступ к авиакомпаниям с учётом их лимитов.
 */
final class AirlineRequests {
    private final AirlineClient client;
    private final Map<String, Semaphore> permits;

    AirlineRequests(Kit kit) {
        this.client = kit.client();
        var limits = new HashMap<String, Semaphore>();
        kit.limits().forEach((airline, limit) -> limits.put(airline, new Semaphore(limit)));
        this.permits = Map.copyOf(limits);
    }

    void fetch(SearchPrices search, PriceKey key) throws InterruptedException {
        Semaphore airline = permits.get(key.airline());
        while (true) {
            long remaining = search.remainingNanos();
            if (remaining <= 0 || !airline.tryAcquire(remaining, TimeUnit.NANOSECONDS)) {
                return;
            }

            PriceResult response;
            try {
                // Пока задача ждала место у авиакомпании, часть времени уже могла уйти.
                remaining = search.remainingNanos();
                if (remaining <= 0) {
                    return;
                }
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                response = client.get(key, search.searchId(), Duration.ofNanos(remaining));
            } finally {
                // При таймауте или interrupt get сначала отправляет CANCEL. Только затем освобождаем место.
                airline.release();
            }

            if (response.ok()) {
                search.record(key, response);
                return;
            }
            if (response.kind() != PriceResult.Kind.ERR) {
                return;
            }
            // ERR допускает повтор. Перезапрашиваем место в общей очереди и снова проверяем дедлайн.
        }
    }
}
