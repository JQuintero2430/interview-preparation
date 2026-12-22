package dev.interview.concurrency.m12.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §1: the two ways to abandon a wait for an explicit lock, and the one that cannot be abandoned.
class LockInterruptionTest {

    @Test
    @DisplayName("M12 §1 · a thread waiting in lockInterruptibly leaves with InterruptedException when interrupted")
    void lockInterruptiblyLeavesOnInterrupt() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        AtomicReference<String> outcome = new AtomicReference<>();
        AtomicBoolean statusAfter = new AtomicBoolean(true);
        lock.lock();
        try {
            Thread waiter = Threads.startDaemon("waiter", () -> {
                try {
                    lock.lockInterruptibly();
                    lock.unlock();
                    outcome.set("acquired");
                } catch (InterruptedException e) {
                    outcome.set("InterruptedException");
                    statusAfter.set(Thread.currentThread().isInterrupted());
                }
            });
            ThreadStates.awaitState(waiter, Thread.State.WAITING); // parked in the lock's queue
            waiter.interrupt();
            Threads.joinAll(Threads.DEFAULT_BOUND, waiter); // leaves while the lock is still held
        } finally {
            lock.unlock();
        }

        assertThat(outcome).hasValue("InterruptedException");
        assertThat(statusAfter).isFalse(); // throwing cleared the interrupt status
    }

    @Test
    @DisplayName("M12 §1 · a thread waiting in lock() stays waiting after interrupt and keeps its interrupt status")
    void lockIgnoresInterrupt() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        AtomicBoolean statusAfterAcquire = new AtomicBoolean();
        lock.lock();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            lock.lock();
            try {
                statusAfterAcquire.set(Thread.currentThread().isInterrupted());
            } finally {
                lock.unlock();
            }
        });
        try {
            ThreadStates.awaitState(waiter, Thread.State.WAITING);
            waiter.interrupt();
            ThreadStates.awaitState(waiter, Thread.State.WAITING); // parks again
            assertThat(waiter.isAlive()).isTrue();
            assertThat(lock.hasQueuedThread(waiter)).isTrue(); // still in the queue
        } finally {
            lock.unlock();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, waiter);

        assertThat(statusAfterAcquire).isTrue(); // the interrupt was remembered, not acted on
    }

    @Test
    @DisplayName("M12 §1 · lockInterruptibly on an already interrupted thread throws even when the lock is free")
    void interruptedOnEntryThrows() {
        ReentrantLock lock = new ReentrantLock();
        Thread.currentThread().interrupt();
        String outcome;
        try {
            lock.lockInterruptibly();
            lock.unlock();
            outcome = "acquired";
        } catch (InterruptedException e) {
            outcome = "InterruptedException";
        }

        assertThat(outcome).isEqualTo("InterruptedException");
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
        assertThat(lock.isLocked()).isFalse();
    }

    @Test
    @DisplayName("M12 §1 · a timed tryLock is also interruptible: InterruptedException before the timeout")
    void timedTryLockIsInterruptible() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        AtomicReference<String> outcome = new AtomicReference<>();
        lock.lock();
        try {
            Thread waiter = Threads.startDaemon("waiter", () -> {
                try {
                    outcome.set(lock.tryLock(1, TimeUnit.HOURS) ? "acquired" : "timed out");
                } catch (InterruptedException e) {
                    outcome.set("InterruptedException");
                }
            });
            ThreadStates.awaitState(waiter, Thread.State.TIMED_WAITING);
            waiter.interrupt();
            Threads.joinAll(Threads.DEFAULT_BOUND, waiter);
        } finally {
            lock.unlock();
        }

        assertThat(outcome).hasValue("InterruptedException");
    }
}
