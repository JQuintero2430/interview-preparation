package dev.interview.concurrency.m12.s02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §2: the Condition contract on a ReentrantLock, and what AbstractQueuedSynchronizer does on await and signal.
class ConditionBasicsTest {

    @Test
    @DisplayName("M12 §2 · await releases the lock so another thread can take it, and restores the hold count")
    void awaitReleasesTheLock() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        Condition changed = lock.newCondition();
        AtomicBoolean ready = new AtomicBoolean(); // guarded by lock
        AtomicInteger holdsAfterAwait = new AtomicInteger();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            lock.lock();
            lock.lock(); // hold count 2: await must release both holds, and give both back
            try {
                while (!ready.get()) {
                    changed.awaitUninterruptibly();
                }
                holdsAfterAwait.set(lock.getHoldCount());
            } finally {
                lock.unlock();
                lock.unlock();
            }
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING); // parked in await, not in lock()

        assertThat(lock.tryLock()).isTrue(); // the lock is free although the waiter took it twice
        try {
            assertThat(lock.hasWaiters(changed)).isTrue();
            assertThat(lock.getWaitQueueLength(changed)).isEqualTo(1);
            ready.set(true);
            changed.signal();
        } finally {
            lock.unlock();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, waiter);

        assertThat(holdsAfterAwait).hasValue(2);
    }

    @Test
    @DisplayName("M12 §2 · signal and await without holding the lock throw IllegalMonitorStateException")
    void signalNeedsTheLock() {
        ReentrantLock lock = new ReentrantLock();
        Condition changed = lock.newCondition();

        assertThatThrownBy(changed::signal).isInstanceOf(IllegalMonitorStateException.class);
        assertThatThrownBy(changed::signalAll).isInstanceOf(IllegalMonitorStateException.class);
        assertThatThrownBy(changed::await).isInstanceOf(IllegalMonitorStateException.class);
        assertThatThrownBy(() -> lock.hasWaiters(changed)).isInstanceOf(IllegalMonitorStateException.class);
    }

    @Test
    @DisplayName("M12 §2 · signal wakes a waiter of that condition only")
    void signalWakesOnlyItsCondition() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        Condition notEmpty = lock.newCondition();
        Condition notFull = lock.newCondition();
        AtomicBoolean consumerGo = new AtomicBoolean(); // guarded by lock
        AtomicBoolean producerGo = new AtomicBoolean(); // guarded by lock
        Thread consumer = Threads.startDaemon("consumer", () -> awaitFlag(lock, notEmpty, consumerGo));
        Thread producer = Threads.startDaemon("producer", () -> awaitFlag(lock, notFull, producerGo));
        try {
            ThreadStates.awaitState(consumer, Thread.State.WAITING);
            ThreadStates.awaitState(producer, Thread.State.WAITING);

            lock.lock();
            try {
                consumerGo.set(true);
                notEmpty.signal();
            } finally {
                lock.unlock();
            }
            Threads.joinAll(Threads.DEFAULT_BOUND, consumer);

            assertThat(producer.getState()).isEqualTo(Thread.State.WAITING);
            lock.lock();
            try {
                assertThat(lock.hasWaiters(notEmpty)).isFalse();
                assertThat(lock.getWaitQueueLength(notFull)).isEqualTo(1); // the producer was not disturbed
                producerGo.set(true);
                notFull.signal();
            } finally {
                lock.unlock();
            }
        } finally {
            consumer.interrupt();
            producer.interrupt();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, producer);
    }

    @Test
    @DisplayName("M12 §2 · signal moves the waiter from the condition queue to the lock queue; it runs after unlock")
    void signalMovesTheWaiterToTheLockQueue() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        Condition changed = lock.newCondition();
        AtomicBoolean ready = new AtomicBoolean(); // guarded by lock
        AtomicBoolean returned = new AtomicBoolean();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            awaitFlag(lock, changed, ready);
            returned.set(true);
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING);

        lock.lock();
        try {
            assertThat(LockSupport.getBlocker(waiter).getClass().getName())
                    .isEqualTo("java.util.concurrent.locks.AbstractQueuedSynchronizer$ConditionObject");
            assertThat(lock.hasQueuedThread(waiter)).isFalse(); // in the condition queue only
            ready.set(true);
            changed.signal();

            assertThat(lock.hasWaiters(changed)).isFalse();
            assertThat(lock.hasQueuedThread(waiter)).isTrue(); // now queued for the lock, which this thread holds
            assertThat(returned).isFalse(); // await cannot return before it holds the lock again
        } finally {
            lock.unlock();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, waiter);

        assertThat(returned).isTrue();
    }

    @Test
    @DisplayName("M12 §2 · an interrupted await throws only after it holds the lock again")
    void interruptedAwaitReacquiresBeforeThrowing() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        Condition changed = lock.newCondition();
        AtomicReference<String> outcome = new AtomicReference<>();
        AtomicBoolean heldWhenThrown = new AtomicBoolean();
        AtomicBoolean statusAfter = new AtomicBoolean(true);
        Thread waiter = Threads.startDaemon("waiter", () -> {
            lock.lock();
            try {
                changed.await();
                outcome.set("returned");
            } catch (InterruptedException e) {
                outcome.set("InterruptedException");
                heldWhenThrown.set(lock.isHeldByCurrentThread());
                statusAfter.set(Thread.currentThread().isInterrupted());
            } finally {
                lock.unlock();
            }
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING);

        lock.lock();
        try {
            waiter.interrupt();
            awaitQueuedFor(lock, waiter); // woke, left the condition queue, now waits for the lock this thread holds
            assertThat(outcome).hasNullValue();
        } finally {
            lock.unlock();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, waiter);

        assertThat(outcome).hasValue("InterruptedException");
        assertThat(heldWhenThrown).isTrue();
        assertThat(statusAfter).isFalse();
    }

    @Test
    @DisplayName("M12 §2 · awaitUninterruptibly keeps waiting after interrupt and returns with the status set")
    void awaitUninterruptiblyKeepsWaiting() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        Condition changed = lock.newCondition();
        AtomicBoolean ready = new AtomicBoolean(); // guarded by lock
        AtomicBoolean statusAfter = new AtomicBoolean();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            lock.lock();
            try {
                while (!ready.get()) {
                    changed.awaitUninterruptibly();
                }
                statusAfter.set(Thread.currentThread().isInterrupted());
            } finally {
                lock.unlock();
            }
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING);
        waiter.interrupt();
        lock.lock();
        try {
            assertThat(lock.hasWaiters(changed)).isTrue(); // still in the condition queue, waiting for the signal
            ready.set(true);
            changed.signal();
        } finally {
            lock.unlock();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, waiter);

        assertThat(statusAfter).isTrue();
    }

    @Test
    @DisplayName("M12 §2 · awaitNanos returns a non-positive value once its time has elapsed without a signal")
    void awaitNanosReportsTheTimeLeft() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        Condition never = lock.newCondition();
        long timeout = Duration.ofMillis(100).toNanos();
        AtomicLong left = new AtomicLong(timeout);
        long start = System.nanoTime();
        lock.lock();
        try {
            while (left.get() > 0) { // the loop of the Javadoc: a spurious wake-up only shortens the next wait
                left.set(never.awaitNanos(left.get()));
            }
            assertThat(lock.isHeldByCurrentThread()).isTrue();
        } finally {
            lock.unlock();
        }
        long elapsed = System.nanoTime() - start;

        assertThat(left.get()).isLessThanOrEqualTo(0);
        assertThat(elapsed).isGreaterThanOrEqualTo(timeout).isLessThan(TimeUnit.SECONDS.toNanos(5));
    }

    // Polls with a bound: no API reports the moment a thread joins the lock's queue.
    private static void awaitQueuedFor(ReentrantLock lock, Thread thread) {
        long deadline = System.nanoTime() + ThreadStates.DEFAULT_TIMEOUT.toNanos();
        while (!lock.hasQueuedThread(thread)) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError(thread.getName() + " never queued for the lock; it is " + thread.getState());
            }
            LockSupport.parkNanos(1_000_000);
        }
    }

    private static void awaitFlag(ReentrantLock lock, Condition condition, AtomicBoolean flag) {
        lock.lock();
        try {
            while (!flag.get()) {
                condition.await();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // cleanup path of a failed test: end the thread
        } finally {
            lock.unlock();
        }
    }
}
