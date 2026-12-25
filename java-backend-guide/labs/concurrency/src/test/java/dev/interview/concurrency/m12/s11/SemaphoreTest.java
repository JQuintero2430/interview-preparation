package dev.interview.concurrency.m12.s11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class SemaphoreTest {

    @RepeatedTest(20)
    @DisplayName("M12 §11 · a Semaphore never lets more than N callers in")
    void neverMoreThanN() throws InterruptedException {
        Semaphore permits = new Semaphore(3);
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger highWater = new AtomicInteger();

        Threads.runConcurrently(16, () -> {
            for (int i = 0; i < 200; i++) {
                permits.acquireUninterruptibly();
                try {
                    int now = inside.incrementAndGet();
                    highWater.accumulateAndGet(now, Math::max);
                    Thread.onSpinWait();
                    inside.decrementAndGet();
                } finally {
                    permits.release();
                }
            }
        });

        assertThat(highWater.get()).isBetween(1, 3);
        assertThat(permits.availablePermits()).isEqualTo(3);
    }

    @Test
    @DisplayName("M12 §11 · release without acquire raises the available permits above the initial count")
    void overRelease() {
        Semaphore permits = new Semaphore(2);
        permits.release(); // nobody acquired: the semaphore does not know or care
        permits.release();
        assertThat(permits.availablePermits()).isEqualTo(4);
        assertThat(permits.tryAcquire(4)).isTrue(); // four callers can now be inside a limit of two
    }

    @Test
    @DisplayName("M12 §11 · an exception path that skips release leaks a permit for good")
    void leakedPermit() {
        Semaphore permits = new Semaphore(2);
        for (int i = 0; i < 2; i++) {
            try {
                permits.acquireUninterruptibly();
                callThatFails();
                permits.release(); // not in finally: skipped by the exception
            } catch (IllegalStateException expected) {
                // the caller logs and moves on; the permit is gone
            }
        }
        assertThat(permits.availablePermits()).isZero();
        assertThat(permits.tryAcquire()).isFalse();
    }

    @Test
    @DisplayName("M12 §11 · tryAcquire with a timeout returns false within its bound when no permit is free")
    void timedTryAcquire() throws InterruptedException {
        Semaphore permits = new Semaphore(0);
        long start = System.nanoTime();
        assertThat(permits.tryAcquire(100, TimeUnit.MILLISECONDS)).isFalse();
        Duration waited = Duration.ofNanos(System.nanoTime() - start);
        assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(100)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    @DisplayName("M12 §11 · permits have no owner: another thread's release lets a waiting acquire through")
    void noOwnership() throws InterruptedException {
        Semaphore permits = new Semaphore(1);
        permits.acquire(); // taken by the test thread
        AtomicBoolean entered = new AtomicBoolean();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            permits.acquireUninterruptibly();
            entered.set(true);
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING);
        assertThat(LockSupport.getBlocker(waiter).getClass().getName())
                .isEqualTo("java.util.concurrent.Semaphore$NonfairSync");
        Thread other = Threads.startDaemon("other", permits::release); // never acquired anything
        Threads.joinAll(Duration.ofSeconds(5), other, waiter);
        assertThat(entered).isTrue();
    }

    @Test
    @DisplayName("M12 §11 · a negative initial count needs releases before any acquire succeeds")
    void negativeInitialPermits() {
        Semaphore permits = new Semaphore(-1);
        assertThat(permits.tryAcquire()).isFalse();
        permits.release();
        assertThat(permits.availablePermits()).isZero();
        assertThat(permits.tryAcquire()).isFalse();
        permits.release();
        assertThat(permits.tryAcquire()).isTrue();
    }

    @Test
    @DisplayName("M12 §11 · releasing past Integer.MAX_VALUE permits throws an Error")
    void releaseOverflow() {
        Semaphore permits = new Semaphore(Integer.MAX_VALUE);
        assertThatThrownBy(permits::release).isInstanceOf(Error.class).hasMessage("Maximum permit count exceeded");
    }

    @Test
    @DisplayName("M12 §11 · drainPermits takes every available permit at once and returns how many")
    void drainPermits() {
        Semaphore permits = new Semaphore(5);
        assertThat(permits.tryAcquire(2)).isTrue();
        assertThat(permits.drainPermits()).isEqualTo(3);
        assertThat(permits.availablePermits()).isZero();
    }

    private static void callThatFails() {
        throw new IllegalStateException("partner returned 503");
    }
}
