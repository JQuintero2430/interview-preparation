package dev.interview.concurrency.m13.s12;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// Two levels of work (M13 §12): a cart task fans out one price task per item and adds the prices. `totalBlocking`
// keeps a cart thread waiting for its price tasks, so the two levels must run on different pools: when `carts` and
// `prices` are the same bounded pool and every thread holds a cart, the price tasks wait in that pool's queue behind
// the threads that wait for them (thread-starvation deadlock). `totalComposed` never blocks a pool thread on another
// task, so it completes on any pool, shared or not.
public final class CartTotals {

    private final ExecutorService carts;
    private final ExecutorService prices;
    private final CartPricing pricing;
    private final Duration deadline;

    public CartTotals(ExecutorService carts, ExecutorService prices, CartPricing pricing, Duration deadline) {
        this.carts = carts;
        this.prices = prices;
        this.pricing = pricing;
        this.deadline = deadline;
    }

    public Future<Long> totalBlocking(String cartId) {
        return carts.submit(
                () -> sumWithin(submitPrices(pricing.items(cartId)), System.nanoTime() + deadline.toNanos()));
    }

    public CompletableFuture<Long> totalComposed(String cartId) {
        return CompletableFuture.supplyAsync(() -> pricing.items(cartId), carts)
                .thenCompose(this::priceAll)
                .orTimeout(deadline.toNanos(), TimeUnit.NANOSECONDS);
    }

    private List<Future<Long>> submitPrices(List<String> items) {
        List<Future<Long>> futures = new ArrayList<>();
        for (String item : items) {
            futures.add(prices.submit(() -> pricing.price(item)));
        }
        return futures;
    }

    // Waits for every price within one shared deadline; on any failure, cancels the prices nobody will read.
    private static long sumWithin(List<Future<Long>> futures, long deadlineNanos)
            throws InterruptedException, ExecutionException, TimeoutException {
        try {
            long total = 0;
            for (Future<Long> future : futures) {
                total += future.get(deadlineNanos - System.nanoTime(), TimeUnit.NANOSECONDS);
            }
            return total;
        } finally {
            futures.forEach(future -> future.cancel(true));
        }
    }

    // A stage per price, joined by allOf: no thread waits while the prices are queued or running.
    private CompletableFuture<Long> priceAll(List<String> items) {
        List<CompletableFuture<Long>> futures = items.stream()
                .map(item -> CompletableFuture.supplyAsync(() -> pricing.price(item), prices))
                .toList();
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .thenApply(done ->
                        futures.stream().mapToLong(CompletableFuture::join).sum());
    }
}
