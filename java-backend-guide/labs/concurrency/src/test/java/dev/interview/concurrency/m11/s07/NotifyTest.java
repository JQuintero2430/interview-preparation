package dev.interview.concurrency.m11.s07;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NotifyTest {

    private static final int WAITERS = 3;

    private final Object lock = new Object();
    private boolean open; // guarded by lock
    private int tokens; // guarded by lock
    private int wakeUps; // guarded by lock: returns from wait(), whatever woke the thread

    @Test
    @DisplayName("M11 §7 · notify wakes one waiter, and it stays BLOCKED until the notifier leaves the monitor")
    void notify_wakesOne_whichWaitsForTheMonitor() throws InterruptedException {
        List<Thread> waiters = Waiters.start(WAITERS, "m11-s07-notify", this::awaitOpen);
        Waiters.awaitCount(waiters, Thread.State.WAITING, WAITERS);

        synchronized (lock) {
            open = true;
            lock.notify();
            // Removed from the wait set, but it needs the monitor back, and this thread still holds it.
            Waiters.awaitCount(waiters, Thread.State.BLOCKED, 1);
            assertThat(Waiters.countIn(waiters, Thread.State.WAITING)).isEqualTo(WAITERS - 1);
        }

        // Once the monitor is free, the notified thread passes; the other two were never woken, although the
        // condition they wait for is now true. (Only a spurious wake-up, which the JLS permits, could move one.)
        Waiters.awaitCount(waiters, Thread.State.TERMINATED, 1);
        assertThat(Waiters.countIn(waiters, Thread.State.WAITING)).isEqualTo(WAITERS - 1);

        synchronized (lock) {
            lock.notifyAll();
        }
        Waiters.assertAllFinish(waiters);
    }

    @Test
    @DisplayName("M11 §7 · notifyAll wakes every waiter, and they re-acquire the monitor one at a time")
    void notifyAll_wakesEveryone() throws InterruptedException {
        List<Thread> waiters = Waiters.start(WAITERS, "m11-s07-notifyall", this::awaitOpen);
        Waiters.awaitCount(waiters, Thread.State.WAITING, WAITERS);

        synchronized (lock) {
            open = true;
            lock.notifyAll();
            Waiters.awaitCount(waiters, Thread.State.BLOCKED, WAITERS); // all woken, all need this monitor
        }

        Waiters.assertAllFinish(waiters);
    }

    @Test
    @DisplayName("M11 §7 · after notifyAll, waiters whose condition is still false re-check it and wait again")
    void notifyAll_losersReCheckAndWaitAgain() throws InterruptedException {
        List<Thread> waiters = Waiters.start(WAITERS, "m11-s07-token", this::takeToken);
        Waiters.awaitCount(waiters, Thread.State.WAITING, WAITERS);

        synchronized (lock) {
            tokens = 1; // one token for three waiters
            lock.notifyAll();
        }

        awaitWakeUps(WAITERS); // every waiter returned from wait() at least once
        Waiters.awaitCount(waiters, Thread.State.TERMINATED, 1); // exactly one got the token
        Waiters.awaitCount(waiters, Thread.State.WAITING, WAITERS - 1); // the others saw 0 tokens and waited again

        synchronized (lock) {
            tokens = WAITERS - 1;
            lock.notifyAll();
        }
        Waiters.assertAllFinish(waiters);
        synchronized (lock) {
            assertThat(tokens).isZero();
        }
    }

    private void awaitOpen() throws InterruptedException {
        synchronized (lock) {
            while (!open) {
                lock.wait();
            }
        }
    }

    private void takeToken() throws InterruptedException {
        synchronized (lock) {
            while (tokens == 0) {
                lock.wait();
                wakeUps++;
            }
            tokens--;
        }
    }

    private void awaitWakeUps(int atLeast) {
        long deadline = System.nanoTime() + Waiters.BOUND.toNanos();
        while (wakeUpsSoFar() < atLeast) {
            assertThat(System.nanoTime() - deadline).as("wake-ups seen in time").isNegative();
            LockSupport.parkNanos(Duration.ofMillis(1).toNanos());
        }
    }

    private int wakeUpsSoFar() {
        synchronized (lock) {
            return wakeUps;
        }
    }
}
