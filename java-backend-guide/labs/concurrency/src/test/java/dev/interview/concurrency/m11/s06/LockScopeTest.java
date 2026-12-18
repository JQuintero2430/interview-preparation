package dev.interview.concurrency.m11.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LockScopeTest {

    @Test
    @DisplayName("M11 §6 · a lock held across a remote call blocks a caller who wants a cached rate")
    void lockedCache_blocksCachedReadsDuringAFetch() throws InterruptedException {
        SlowSource source = new SlowSource();
        LockedRateCache cache = new LockedRateCache(source);
        source.release("EUR/USD");
        cache.rate("EUR/USD"); // cached now

        Thread fetcher = Workers.start("m11-s06-fetcher", () -> cache.rate("GBP/USD"));
        Thread reader = null;
        try {
            source.awaitCall("GBP/USD");
            AtomicLong cachedRate = new AtomicLong();
            reader = Workers.start("m11-s06-reader", () -> cachedRate.set(cache.rate("EUR/USD")));
            ThreadStates.awaitState(reader, Thread.State.BLOCKED);
        } finally {
            source.release("GBP/USD");
        }
        Workers.assertFinishes(fetcher);
        Workers.assertFinishes(reader);
    }

    @Test
    @DisplayName("M11 §6 · with the remote call outside the lock, a cached rate is served during a fetch")
    void rateCache_servesCachedReadsDuringAFetch() throws InterruptedException {
        SlowSource source = new SlowSource();
        RateCache cache = new RateCache(source);
        source.release("EUR/USD");
        long eurUsd = cache.rate("EUR/USD");

        Thread fetcher = Workers.start("m11-s06-fetcher", () -> cache.rate("GBP/USD"));
        try {
            source.awaitCall("GBP/USD");
            AtomicLong cachedRate = new AtomicLong();
            Workers.runAndAssertFinishes("m11-s06-reader", () -> cachedRate.set(cache.rate("EUR/USD")));
            assertThat(cachedRate.get()).isEqualTo(eurUsd);
            assertThat(fetcher.getState()).isNotEqualTo(Thread.State.TERMINATED);
        } finally {
            source.release("GBP/USD");
        }
        Workers.assertFinishes(fetcher);
        assertThat(cache.rate("GBP/USD")).isEqualTo(SlowSource.RATE);
    }

    // A remote source whose calls wait until the test releases their pair.
    private static final class SlowSource implements RateSource {

        static final long RATE = 1_085_000;

        private final java.util.Map<String, CountDownLatch> called = new java.util.concurrent.ConcurrentHashMap<>();
        private final java.util.Map<String, CountDownLatch> released = new java.util.concurrent.ConcurrentHashMap<>();

        @Override
        public long fetchMicros(String pair) {
            latch(called, pair).countDown();
            try {
                latch(released, pair).await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return RATE;
        }

        void awaitCall(String pair) throws InterruptedException {
            assertThat(latch(called, pair).await(Workers.BOUND.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS))
                    .as("the source was called for %s", pair)
                    .isTrue();
        }

        void release(String pair) {
            latch(released, pair).countDown();
        }

        private static CountDownLatch latch(java.util.Map<String, CountDownLatch> latches, String pair) {
            return latches.computeIfAbsent(pair, p -> new CountDownLatch(1));
        }
    }
}
