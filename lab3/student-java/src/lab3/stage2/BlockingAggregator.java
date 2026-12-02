package lab3.stage2;

import lab3.Kit;
import lab3.PriceKey;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Сетевые вызовы выполняются в фиксированном пуле обычных потоков. */
public final class BlockingAggregator extends PricingAggregator {
    private final ThreadPoolExecutor workers;

    public BlockingAggregator(Kit kit) {
        // Координатор ждёт окончания поиска отдельно от пула, в котором должны выполняться его запросы.
        super(kit, Executors.newCachedThreadPool(Thread.ofPlatform().name("blocking-search-", 0).factory()));
        int size = kit.intOption("pool", 200);
        this.workers = new ThreadPoolExecutor(size, size, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(),
                Thread.ofPlatform().name("blocking-price-", 0).factory());
    }

    @Override
    void collect(SearchPrices search) throws InterruptedException {
        var done = new CountDownLatch(search.keys().size());
        var tasks = search.keys().stream()
                .map((key) -> new PriceTask(search, key, done))
                .toList();

        try {
            for (PriceTask task : tasks) {
                if (search.remainingNanos() <= 0) {
                    break;
                }
                workers.execute(task);
            }
            //noinspection ResultOfMethodCallIgnored
            done.await(Math.max(0, search.remainingNanos()), TimeUnit.NANOSECONDS);
        } finally {
            if (done.getCount() != 0) {
                for (PriceTask task : tasks) {
                    if (task.cancel()) {
                        workers.remove(task);
                    }
                }
                // Прерывание только запускает отмену. Дожидаемся выхода из get, прежде чем отдавать Answer.
                awaitCleanup(done);
            }
        }
        for (PriceTask task : tasks) {
            if (task.failure != null) {
                throw task.failure;
            }
        }
    }

    private static void awaitCleanup(CountDownLatch done) throws InterruptedException {
        boolean interrupted = false;
        while (true) {
            try {
                done.await();
                break;
            } catch (InterruptedException e) {
                // Даже при повторном interrupt нужно дождаться отправки всех CANCEL.
                interrupted = true;
            }
        }
        if (interrupted) {
            throw new InterruptedException();
        }
    }

    @Override
    public void close() {
        try {
            super.close();
        } finally {
            workers.close();
        }
    }

    private final class PriceTask implements Runnable {
        private final SearchPrices search;
        private final PriceKey key;
        private final CountDownLatch done;
        private Thread worker;
        private boolean finished;
        private RuntimeException failure;

        PriceTask(SearchPrices search, PriceKey key, CountDownLatch done) {
            this.search = search;
            this.key = key;
            this.done = done;
        }

        @Override
        public void run() {
            synchronized (this) {
                if (finished) {
                    return;
                }
                worker = Thread.currentThread();
            }
            try {
                requests.fetch(search, key);
            } catch (InterruptedException e) {
                worker.interrupt();
            } catch (RuntimeException e) {
                failure = e;
            } finally {
                synchronized (this) {
                    worker = null;
                    finished = true;
                    done.countDown();
                }
            }
        }

        /** Отменяет задачу. Возвращает true, если её ещё можно убрать из очереди пула. */
        synchronized boolean cancel() {
            if (finished) {
                return false;
            }
            if (worker != null) {
                // Защита worker тем же монитором исключает прерывание после перехода потока к другой задаче.
                worker.interrupt();
                return false;
            }
            finished = true;
            done.countDown();
            return true;
        }
    }
}
