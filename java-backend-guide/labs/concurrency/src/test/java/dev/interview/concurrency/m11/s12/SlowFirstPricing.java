package dev.interview.concurrency.m11.s12;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

// Test double for M11 §12: prices like the PriceList it wraps, but the first call stops until the test releases it,
// so the test can run a whole second checkout while the first one is in the middle of pricing. Every later call
// passes straight through.
final class SlowFirstPricing implements Pricing {

    private static final Duration BOUND = Duration.ofSeconds(10);

    private final Pricing prices;
    private final AtomicBoolean first = new AtomicBoolean(true);
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    SlowFirstPricing(Pricing prices) {
        this.prices = prices;
    }

    @Override
    public long totalOf(Order order) {
        long total = prices.totalOf(order);
        if (first.compareAndSet(true, false)) {
            entered.countDown();
            awaitRelease();
        }
        return total;
    }

    void awaitFirstCallInside() throws InterruptedException {
        if (!entered.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)) {
            throw new AssertionError("the first checkout never reached pricing");
        }
    }

    void releaseFirstCall() {
        release.countDown();
    }

    private void awaitRelease() {
        try {
            if (!release.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("never released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while held in pricing", e);
        }
    }
}
