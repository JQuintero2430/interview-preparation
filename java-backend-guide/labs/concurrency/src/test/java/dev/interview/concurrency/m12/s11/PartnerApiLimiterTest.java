package dev.interview.concurrency.m12.s11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class PartnerApiLimiterTest {

    @RepeatedTest(20)
    @DisplayName("M12 §11 · PartnerApiLimiter keeps in-flight calls at or below its limit and leaks no permit on"
            + " failures")
    void limitAndNoLeak() throws InterruptedException {
        PartnerApiLimiter limiter = new PartnerApiLimiter(4);
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger highWater = new AtomicInteger();
        AtomicInteger calls = new AtomicInteger();

        Threads.runConcurrently(16, () -> {
            for (int i = 0; i < 100; i++) {
                int n = calls.incrementAndGet();
                try {
                    limiter.call(
                            () -> {
                                highWater.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
                                try {
                                    if (n % 7 == 0) {
                                        throw new IllegalStateException("partner returned 503");
                                    }
                                    return n;
                                } finally {
                                    inFlight.decrementAndGet();
                                }
                            },
                            Duration.ofSeconds(5));
                } catch (IllegalStateException expected) {
                    // the failed call; its permit must come back anyway
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        });

        assertThat(highWater.get()).isBetween(1, 4);
        assertThat(limiter.availablePermits()).isEqualTo(4);
    }

    @Test
    @DisplayName("M12 §11 · PartnerApiLimiter fails with TimeoutException within maxWait when every permit is busy")
    void failsFastWhenFull() throws InterruptedException {
        PartnerApiLimiter limiter = new PartnerApiLimiter(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Threads.startDaemon("holder", () -> {
            try {
                limiter.call(() -> release.await(10, TimeUnit.SECONDS), Duration.ofSeconds(1));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        ThreadStates.awaitState(holder, Thread.State.TIMED_WAITING); // inside the call, holding the permit
        try {
            long start = System.nanoTime();
            assertThatThrownBy(() -> limiter.call(() -> "never runs", Duration.ofMillis(100)))
                    .isInstanceOf(TimeoutException.class)
                    .hasMessage("no permit within PT0.1S");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        } finally {
            release.countDown();
        }
        Threads.joinAll(Duration.ofSeconds(5), holder);
        assertThat(limiter.availablePermits()).isEqualTo(1); // the timed-out caller did not release anything
    }
}
