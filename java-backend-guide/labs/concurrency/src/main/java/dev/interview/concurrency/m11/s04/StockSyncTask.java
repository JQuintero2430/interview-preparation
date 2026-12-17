package dev.interview.concurrency.m11.s04;

import java.io.IOException;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

// A Runnable boundary (M11 §4): run() cannot declare InterruptedException, so it catches it, restores the interrupt
// status for the code that owns the thread, and returns. A cancellation is not a failure, so it is not reported as one.
public final class StockSyncTask implements Runnable {

    private static final int MAX_ATTEMPTS = 5;
    private static final Duration PAUSE = Duration.ofSeconds(1);

    private final Retry.Attempt<Integer> fetchStock;
    private final IntConsumer onStock;
    private final Consumer<IOException> onFailure;

    public StockSyncTask(Retry.Attempt<Integer> fetchStock, IntConsumer onStock, Consumer<IOException> onFailure) {
        this.fetchStock = fetchStock;
        this.onStock = onStock;
        this.onFailure = onFailure;
    }

    @Override
    public void run() {
        try {
            onStock.accept(Retry.withPause(fetchStock, MAX_ATTEMPTS, PAUSE));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // cannot rethrow from run(): keep the request visible to the owner
        } catch (IOException e) {
            onFailure.accept(e);
        }
    }
}
