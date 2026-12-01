package lab3.stage1;

import lab3.stage1.RouteSearch.FirstFlights;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.function.LongConsumer;

/** Держит один пул на все запросы или выполняет их в вызывающем потоке. */
public final class SearchRunner implements AutoCloseable {
    public static final int DEFAULT_THRESHOLD = 8;

    public enum Mode {
        SEQUENTIAL, FIXED, FORKJOIN;

        public String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final RouteSearch search;
    private final Mode mode;
    private final int threshold;
    private final ExecutorService executor;

    public SearchRunner(RouteSearch search, Mode mode, int threads, int threshold) {
        if (threads < 1 || threshold < 1) {
            throw new IllegalArgumentException("--threads and --threshold must be positive");
        }
        this.search = search;
        this.mode = mode;
        this.threshold = threshold;
        this.executor = switch (mode) {
            case SEQUENTIAL -> null;
            case FIXED -> Executors.newFixedThreadPool(threads);
            case FORKJOIN -> new ForkJoinPool(threads);
        };
    }

    public SearchResult search(SearchQuery query, LongConsumer recordWork) throws InterruptedException, ExecutionException {
        FirstFlights roots = search.firstFlights(query);
        return switch (mode) {
            case SEQUENTIAL -> search.searchRange(roots, roots.start(), roots.end());
            case FIXED -> searchFixed(roots, recordWork);
            case FORKJOIN -> ((ForkJoinPool) executor).invoke(
                    new ForkJoinSearchTask(search, roots, roots.start(), roots.end(), threshold, recordWork));
        };
    }

    /** Отправляет в пул по одной задаче на первый рейс нужного дня и объединяет результаты. */
    private SearchResult searchFixed(FirstFlights roots, LongConsumer recordWork)
            throws InterruptedException, ExecutionException {
        List<Future<SearchResult>> tasks = new ArrayList<>(roots.size());
        for (int i = roots.start(); i < roots.end(); i++) {
            int first = roots.flightIdAt(i);
            tasks.add(executor.submit(() -> {
                SearchResult partial = search.searchFromFirstFlight(roots.origin(), roots.destination(), first);
                if (recordWork != null) {
                    recordWork.accept(partial.count());
                }
                return partial;
            }));
        }
        SearchResult result = new SearchResult();
        for (Future<SearchResult> task : tasks) {
            result.merge(task.get());
        }
        return result;
    }

    @Override
    public void close() {
        if (executor != null) {
            executor.close();
        }
    }
}
