package lab3;

import lab3.stage2.BlockingAggregator;
import lab3.stage2.PricingAggregator;

import java.util.concurrent.CompletableFuture;

/** Your stage 2 solution. Run: ./run.sh --impl lab3.StudentAggregator --rate 100 */
public class StudentAggregator implements Aggregator {
    private final PricingAggregator delegate;

    public StudentAggregator(Kit kit) {
        this.delegate = new BlockingAggregator(kit);
    }

    @Override
    public CompletableFuture<Answer> search(Search search) {
        return delegate.search(search);
    }

    @Override
    public void close() {
        delegate.close();
    }
}
