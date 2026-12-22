package dev.interview.concurrency.m12.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.lang.management.LockInfo;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §1: what monitoring tools see for a thread waiting for a ReentrantLock, compared with a monitor.
class LockObservabilityTest {

    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    @Test
    @DisplayName("M12 §1 · a thread waiting for a ReentrantLock is WAITING, parked on the lock's Sync object")
    void waiterParksOnTheSync() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        Thread owner = Threads.startDaemon("owner", () -> holdUntil(lock, held, done));
        assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            lock.lock();
            lock.unlock();
        });
        try {
            ThreadStates.awaitState(waiter, Thread.State.WAITING);
            ThreadInfo info = THREADS.getThreadInfo(new long[] {waiter.threadId()}, false, false)[0];
            ThreadInfo ownerInfo = THREADS.getThreadInfo(new long[] {owner.threadId()}, false, true)[0];

            assertThat(info.getThreadState()).isEqualTo(Thread.State.WAITING); // never BLOCKED: that is monitors only
            assertThat(info.getLockInfo().getClassName())
                    .isEqualTo("java.util.concurrent.locks.ReentrantLock$NonfairSync");
            assertThat(info.getLockOwnerName()).isEqualTo("owner");
            assertThat(LockSupport.getBlocker(waiter)).isNotNull();
            assertThat(LockSupport.getBlocker(waiter).getClass().getName())
                    .isEqualTo("java.util.concurrent.locks.ReentrantLock$NonfairSync");
            assertThat(Arrays.stream(ownerInfo.getLockedSynchronizers()).map(LockInfo::getClassName))
                    .containsExactly("java.util.concurrent.locks.ReentrantLock$NonfairSync");
        } finally {
            done.countDown();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, owner, waiter);
    }

    @Test
    @DisplayName("M12 §1 · a fair lock's waiter parks on a FairSync")
    void fairLockHasItsOwnSync() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock(true);
        lock.lock();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            lock.lock();
            lock.unlock();
        });
        try {
            ThreadStates.awaitState(waiter, Thread.State.WAITING);
            ThreadInfo info = THREADS.getThreadInfo(waiter.threadId());

            assertThat(lock.isFair()).isTrue();
            assertThat(info.getLockInfo().getClassName())
                    .isEqualTo("java.util.concurrent.locks.ReentrantLock$FairSync");
        } finally {
            lock.unlock();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, waiter);
    }

    @Test
    @DisplayName("M12 §1 · a thread waiting to enter a monitor is BLOCKED on the object itself")
    void monitorWaiterIsBlocked() throws InterruptedException {
        Object monitor = new Object();
        Thread waiter;
        synchronized (monitor) {
            waiter = Threads.startDaemon("waiter", () -> {
                synchronized (monitor) {
                    monitor.hashCode();
                }
            });
            ThreadStates.awaitState(waiter, Thread.State.BLOCKED);
            ThreadInfo info = THREADS.getThreadInfo(waiter.threadId());

            assertThat(info.getLockInfo().getClassName()).isEqualTo("java.lang.Object");
            assertThat(info.getLockOwnerName()).isEqualTo(Thread.currentThread().getName());
            assertThat(LockSupport.getBlocker(waiter)).isNull();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, waiter);
    }

    private static void holdUntil(ReentrantLock lock, CountDownLatch held, CountDownLatch done) {
        lock.lock();
        try {
            held.countDown();
            done.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            lock.unlock();
        }
    }
}
