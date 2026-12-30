package dev.interview.concurrency.m13.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// The caller's deadline and the call's own timeout do different jobs (M13 §9). The fakes never sleep: a slow call
// waits on a latch, and "the call's own timeout" is the fake honoring the timeout it was given.
class GuardedPriceServiceTest {

    private static final Duration BOUND = Duration.ofSeconds(10);
    private static final Duration SHORT = Duration.ofMillis(100);

    @Test
    @DisplayName("M13 §9 · a price that arrives in time is live")
    void livePrice() throws InterruptedException {
        ThreadPoolExecutor pool = clientPool();
        try {
            GuardedPriceService service = new GuardedPriceService((sku, timeout) -> 1_250L, pool, BOUND, BOUND);

            assertThat(service.price("sku-1")).succeedsWithin(BOUND).isEqualTo(PriceQuote.live("sku-1", 1_250));
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §9 · a failing source gives an unavailable quote with a fixed reason, not the message")
    void failingSource() throws InterruptedException {
        ThreadPoolExecutor pool = clientPool();
        try {
            PriceSource broken = (sku, timeout) -> {
                throw new IOException("connection refused by 10.0.4.17:8443");
            };
            GuardedPriceService service = new GuardedPriceService(broken, pool, BOUND, BOUND);

            assertThat(service.price("sku-1"))
                    .succeedsWithin(BOUND)
                    .isEqualTo(PriceQuote.unavailable("sku-1", "error"));
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(5)
    @DisplayName("M13 §9 · a call that honors its own timeout frees its thread and reports call-timeout")
    void callTimeoutFreesTheThread() throws InterruptedException {
        ThreadPoolExecutor pool = clientPool();
        CountDownLatch never = new CountDownLatch(1);
        try {
            PriceSource honorsTimeout = (sku, timeout) -> {
                if (!never.await(timeout.toNanos(), TimeUnit.NANOSECONDS)) {
                    throw new HttpTimeoutException("request timed out");
                }
                return 1_250L;
            };
            GuardedPriceService service = new GuardedPriceService(honorsTimeout, pool, SHORT, BOUND);

            assertThat(service.price("sku-1"))
                    .succeedsWithin(BOUND)
                    .isEqualTo(PriceQuote.unavailable("sku-1", "call-timeout"));
            awaitIdle(pool);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(5)
    @DisplayName("M13 §9 · when only the deadline fires, the caller gets an answer but the call keeps its pool thread")
    void deadlineAloneLeavesTheThreadBusy() throws InterruptedException {
        ThreadPoolExecutor pool = clientPool();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        try {
            PriceSource ignoresTimeout = (sku, timeout) -> {
                started.countDown();
                release.await(BOUND.toNanos(), TimeUnit.NANOSECONDS);
                return 1_250L;
            };
            GuardedPriceService service = new GuardedPriceService(ignoresTimeout, pool, SHORT, SHORT);

            assertThat(service.price("sku-1"))
                    .succeedsWithin(BOUND)
                    .isEqualTo(PriceQuote.unavailable("sku-1", "deadline"));
            assertThat(started.await(BOUND.toNanos(), TimeUnit.NANOSECONDS)).isTrue();
            assertThat(pool.getActiveCount()).isEqualTo(1);

            service.price("sku-2");
            assertThat(pool.getQueue()).hasSize(1);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    // Bounded poll: the worker finishes its bookkeeping just after the future completes, so "idle" is awaited.
    private static void awaitIdle(ThreadPoolExecutor pool) {
        long deadline = System.nanoTime() + BOUND.toNanos();
        while (pool.getActiveCount() != 0) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("the client thread is still busy after " + BOUND);
            }
            Thread.onSpinWait();
        }
    }

    // One client thread, so a thread held by a slow call is visible in the counts. The queue is unbounded on purpose:
    // the second test shows work piling up behind the stuck call.
    private static ThreadPoolExecutor clientPool() {
        return new ThreadPoolExecutor(
                1,
                1,
                0,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                Thread.ofPlatform().name("pricing-client-", 1).daemon().factory());
    }
}
