package lab3.stage2;

import lab3.Kit;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.StructuredTaskScope;

/** Один scope на поиск. Каждая дочерняя задача ждёт цену на своём виртуальном потоке. */
public final class StructuredAggregator extends PricingAggregator {
    public StructuredAggregator(Kit kit) {
        super(kit, Executors.newVirtualThreadPerTaskExecutor());
    }

    @SuppressWarnings("preview")
    @Override
    void collect(SearchPrices search) throws InterruptedException {
        long remaining = search.remainingNanos();
        try (var scope = StructuredTaskScope.open(StructuredTaskScope.Joiner.<Void>awaitAllSuccessfulOrThrow(),
                config -> config.withTimeout(Duration.ofNanos(remaining)))) {
            for (var key : search.keys()) {
                scope.fork(() -> {
                    requests.fetch(search, key);
                    return null;
                });
            }
            scope.join();
        } catch (StructuredTaskScope.TimeoutException e) {
            // Scope прерывает дочерние потоки. Выход из try ждёт, пока get отправит CANCEL и задачи завершатся.
            // Ответы OK сохраняются по мере поступления, поэтому из них можно собрать частичный результат.
        }
    }
}
