package lab3.stage2;

import lab3.Aggregator;
import lab3.Answer;
import lab3.Kit;
import lab3.Search;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/** Переносит ожидание цен с потока стенда на координатор конкретного поиска. */
public abstract class PricingAggregator implements Aggregator {
    final AirlineRequests requests;
    private final ExecutorService coordinators;
    private final long reserveNanos;

    PricingAggregator(Kit kit, ExecutorService coordinators) {
        int reserveMillis = kit.intOption("reserve-ms", 10);
        this.requests = new AirlineRequests(kit);
        this.coordinators = coordinators;
        this.reserveNanos = TimeUnit.MILLISECONDS.toNanos(reserveMillis);
    }

    @Override
    public final CompletableFuture<Answer> search(Search search) {
        // Стенд требует CompletableFuture в сигнатуре. Завершает его один координатор, когда цены собраны.
        var answer = new CompletableFuture<Answer>();
        try {
            coordinators.execute(() -> runSearch(search, answer));
        } catch (RejectedExecutionException e) {
            answer.completeExceptionally(e);
        }
        return answer;
    }

    private void runSearch(Search search, CompletableFuture<Answer> answer) {
        try {
            var prices = new SearchPrices(search, reserveNanos);
            collect(prices);
            answer.complete(prices.answer());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            answer.completeExceptionally(e);
        } catch (RuntimeException | Error e) {
            answer.completeExceptionally(e);
        }
    }

    abstract void collect(SearchPrices search) throws InterruptedException;

    @Override
    public void close() {
        coordinators.close();
    }
}
