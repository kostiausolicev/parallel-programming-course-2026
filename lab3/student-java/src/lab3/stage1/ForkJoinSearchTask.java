package lab3.stage1;

import lab3.stage1.RouteSearch.FirstFlights;

import java.util.concurrent.RecursiveTask;
import java.util.function.LongConsumer;

/** Делит диапазон первых рейсов пополам до заданного порога. */
final class ForkJoinSearchTask extends RecursiveTask<SearchResult> {
    private final RouteSearch search;
    private final FirstFlights roots;
    private final int start;
    private final int end;
    private final int threshold;
    private final LongConsumer recordWork;

    ForkJoinSearchTask(RouteSearch search, FirstFlights roots, int start, int end, int threshold, LongConsumer recordWork) {
        this.search = search;
        this.roots = roots;
        this.start = start;
        this.end = end;
        this.threshold = threshold;
        this.recordWork = recordWork;
    }

    @Override
    protected SearchResult compute() {
        if (end - start <= threshold) {
            SearchResult result = search.searchRange(roots, start, end);
            if (recordWork != null) {
                recordWork.accept(result.count());
            }
            return result;
        }
        int middle = start + (end - start) / 2;
        ForkJoinSearchTask left = new ForkJoinSearchTask(search, roots, start, middle, threshold, recordWork);
        left.fork();
        SearchResult result = new ForkJoinSearchTask(search, roots, middle, end, threshold, recordWork).compute();
        result.merge(left.join());
        return result;
    }
}
