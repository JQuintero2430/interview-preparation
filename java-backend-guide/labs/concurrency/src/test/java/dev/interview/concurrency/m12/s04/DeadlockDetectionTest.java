package dev.interview.concurrency.m12.s04;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import dev.interview.testsupport.ChildJvm;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §4: a lock-order deadlock, formed on purpose with a barrier so it forms on every run, seen by ThreadMXBean and
// ended by interrupting the waiters; then what the detector reports for monitors, and what it cannot see.
class DeadlockDetectionTest {

    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    @Test
    @DisplayName(
            "M12 §4 · two threads taking two ReentrantLocks in opposite order deadlock and ThreadMXBean reports both")
    void oppositeOrderDeadlocks() throws InterruptedException {
        ReentrantLock a = new ReentrantLock();
        ReentrantLock b = new ReentrantLock();
        CyclicBarrier bothHoldOne = new CyclicBarrier(2);
        AtomicReference<Throwable> endedA = new AtomicReference<>();
        AtomicReference<Throwable> endedB = new AtomicReference<>();
        Thread t1 = Threads.startDaemon("takes-a-then-b", () -> lockBoth(a, b, bothHoldOne, endedA));
        Thread t2 = Threads.startDaemon("takes-b-then-a", () -> lockBoth(b, a, bothHoldOne, endedB));
        try {
            long[] cycle = awaitCycle();
            assertThat(cycle).containsExactlyInAnyOrder(t1.threadId(), t2.threadId());
            assertThat(THREADS.findMonitorDeadlockedThreads()).isNull(); // no monitor is involved
            assertThat(t1.getState()).isEqualTo(Thread.State.WAITING);
            assertThat(t2.getState()).isEqualTo(Thread.State.WAITING);
        } finally {
            t1.interrupt(); // lockInterruptibly is the way out; lock() would wait forever
            t2.interrupt();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, t1, t2);
        assertThat(endedA.get()).isInstanceOf(InterruptedException.class);
        assertThat(endedB.get()).isInstanceOf(InterruptedException.class);
        assertThat(a.isLocked()).isFalse();
        assertThat(b.isLocked()).isFalse();
        assertThat(THREADS.findDeadlockedThreads()).isNull();
    }

    // Takes first, waits until the other thread holds its first lock too, then asks for second.
    private static void lockBoth(
            ReentrantLock first, ReentrantLock second, CyclicBarrier bothHoldOne, AtomicReference<Throwable> ended) {
        try {
            first.lockInterruptibly();
            try {
                bothHoldOne.await();
                second.lockInterruptibly();
                second.unlock();
            } finally {
                first.unlock();
            }
        } catch (InterruptedException | BrokenBarrierException e) {
            ended.set(e);
        }
    }

    @Test
    @DisplayName("M12 §4 · a thread waiting for a lock that is not part of a cycle is not reported")
    void plainWaitIsNoDeadlock() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        lock.lock();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            lock.lock();
            lock.unlock();
        });
        try {
            ThreadStates.awaitState(waiter, Thread.State.WAITING);
            assertThat(THREADS.findDeadlockedThreads()).isNull(); // null, not an empty array
        } finally {
            lock.unlock();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, waiter);
    }

    @Test
    @DisplayName("M12 §4 · a cycle through a latch is a deadlock the detector cannot see")
    void latchCycleIsInvisible() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        CountDownLatch ready = new CountDownLatch(1);
        CountDownLatch lockTaken = new CountDownLatch(1);
        AtomicReference<Throwable> holderEnded = new AtomicReference<>();
        // The holder keeps the lock while it waits for "ready"; the only thread that would count "ready" down
        // first needs the lock.
        Thread holder = Threads.startDaemon("holds-lock-awaits-latch", () -> {
            lock.lock();
            try {
                lockTaken.countDown();
                ready.await();
            } catch (InterruptedException e) {
                holderEnded.set(e);
            } finally {
                lock.unlock();
            }
        });
        lockTaken.await();
        Thread signaller = Threads.startDaemon("needs-lock-to-count-down", () -> {
            lock.lock();
            try {
                ready.countDown();
            } finally {
                lock.unlock();
            }
        });
        try {
            ThreadStates.awaitState(holder, Thread.State.WAITING);
            ThreadStates.awaitState(signaller, Thread.State.WAITING);
            assertThat(THREADS.findDeadlockedThreads()).isNull(); // the latch has no owner to follow
        } finally {
            holder.interrupt();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, holder, signaller);
        assertThat(holderEnded.get()).isInstanceOf(InterruptedException.class);
        assertThat(ready.getCount()).isZero(); // once the holder left, the signaller got the lock
    }

    @Test
    @DisplayName("M12 §4 · findDeadlockedThreads also reports a monitor deadlock, which only ending the JVM clears")
    void monitorDeadlockInChildJvm() throws Exception {
        ChildJvm.Result result = ChildJvm.run(MonitorDeadlockProbe.class);

        assertThat(result.exitCode()).isZero(); // main returned and the JVM exited: the stuck threads are daemons
        assertThat(result.lines())
                .containsExactly(
                        "findDeadlockedThreads: holds-a,holds-b", "findMonitorDeadlockedThreads: holds-a,holds-b");
    }

    private static long[] awaitCycle() {
        long deadline = System.nanoTime() + ThreadStates.DEFAULT_TIMEOUT.toNanos();
        long[] cycle;
        while ((cycle = THREADS.findDeadlockedThreads()) == null) {
            if (System.nanoTime() - deadline >= 0) {
                throw new AssertionError("no deadlock found within " + ThreadStates.DEFAULT_TIMEOUT);
            }
            LockSupport.parkNanos(Duration.ofMillis(1).toNanos());
        }
        return cycle;
    }
}
