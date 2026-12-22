package dev.interview.concurrency.m12.s01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §1: ownership, the hold count, tryLock with and without a timeout, and unlock by a non-owner.
class ReentrantLockBasicsTest {

    @Test
    @DisplayName("M12 §1 · tryLock returns false while another thread holds the lock and true for the owner")
    void tryLockSeesTheOwner() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        Thread holder = Threads.startDaemon("holder", () -> {
            lock.lock();
            try {
                held.countDown();
                await(done);
            } finally {
                lock.unlock();
            }
        });
        try {
            assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(lock.tryLock()).isFalse();
            assertThat(lock.isLocked()).isTrue();
            assertThat(lock.isHeldByCurrentThread()).isFalse();
            assertThat(lock.getHoldCount()).isZero(); // the hold count is the calling thread's, not the owner's
            assertThat(lock.toString()).endsWith("[Locked by thread holder]");
        } finally {
            done.countDown();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, holder);

        assertThat(lock.tryLock()).isTrue();
        assertThat(lock.tryLock()).isTrue(); // the owner re-enters
        assertThat(lock.getHoldCount()).isEqualTo(2);
        lock.unlock();
        assertThat(lock.isLocked()).isTrue(); // one hold left
        lock.unlock();
        assertThat(lock.isLocked()).isFalse();
        assertThat(lock.toString()).endsWith("[Unlocked]");
    }

    @Test
    @DisplayName("M12 §1 · a nested call re-enters the lock: the hold count goes to 2 and back to 0")
    void nestedCallReenters() {
        ReentrantLock lock = new ReentrantLock();
        int[] counts = new int[3];

        lock.lock();
        try {
            counts[0] = lock.getHoldCount();
            lock.lock();
            try {
                counts[1] = lock.getHoldCount();
            } finally {
                lock.unlock();
            }
        } finally {
            lock.unlock();
        }
        counts[2] = lock.getHoldCount();

        assertThat(counts).containsExactly(1, 2, 0);
    }

    @Test
    @DisplayName("M12 §1 · unlock by a thread that does not own the lock throws IllegalMonitorStateException")
    void unlockByNonOwnerThrows() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        assertThatThrownBy(lock::unlock).isInstanceOf(IllegalMonitorStateException.class); // not locked at all

        lock.lock();
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread stranger = Threads.startDaemon("stranger", () -> {
            try {
                lock.unlock();
            } catch (Throwable e) {
                thrown.set(e);
            }
        });
        Threads.joinAll(Threads.DEFAULT_BOUND, stranger);
        try {
            assertThat(thrown.get()).isInstanceOf(IllegalMonitorStateException.class);
            assertThat(lock.isHeldByCurrentThread()).isTrue(); // the failed unlock released nothing
        } finally {
            lock.unlock();
        }
    }

    @Test
    @DisplayName("M12 §1 · a timed tryLock gives up within its bound and does not take the lock")
    void timedTryLockGivesUp() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        lock.lock();
        AtomicBoolean acquired = new AtomicBoolean(true);
        AtomicLong waitedNanos = new AtomicLong();
        AtomicBoolean zeroWait = new AtomicBoolean(true);
        Thread caller = Threads.startDaemon("caller", () -> {
            try {
                long start = System.nanoTime();
                acquired.set(lock.tryLock(100, TimeUnit.MILLISECONDS));
                waitedNanos.set(System.nanoTime() - start);
                zeroWait.set(lock.tryLock(0, TimeUnit.SECONDS)); // a timeout <= 0 does not wait at all
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            Threads.joinAll(Duration.ofSeconds(5), caller);
        } finally {
            lock.unlock();
        }

        assertThat(acquired).isFalse();
        assertThat(zeroWait).isFalse();
        assertThat(Duration.ofNanos(waitedNanos.get()))
                .isGreaterThanOrEqualTo(Duration.ofMillis(100))
                .isLessThan(Duration.ofSeconds(5));
        assertThat(lock.isLocked()).isFalse();
    }

    @Test
    @DisplayName("M12 §1 · a lock whose owner thread ends without unlock stays locked")
    void lockOutlivesItsOwner() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        Thread leaker = Threads.startDaemon("leaker", lock::lock); // takes the lock and returns: no unlock
        Threads.joinAll(Threads.DEFAULT_BOUND, leaker);

        assertThat(leaker.isAlive()).isFalse();
        assertThat(lock.isLocked()).isTrue(); // nothing releases it: the JVM does not know about this lock
        assertThat(lock.tryLock(100, TimeUnit.MILLISECONDS)).isFalse();
        assertThat(lock.toString()).endsWith("[Locked by thread leaker]");
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
