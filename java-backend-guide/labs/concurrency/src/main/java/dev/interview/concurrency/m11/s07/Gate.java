package dev.interview.concurrency.m11.s07;

import java.time.Duration;

// A one-shot gate built on a guarded block (M11 §7): threads wait until some thread opens it, then all of them pass.
// The condition lives in a field guarded by a private lock; every wait sits in a loop that re-checks it, and open()
// uses notifyAll because every waiter is waiting for the same event and all of them may proceed.
public final class Gate {

    private final Object lock = new Object();
    private boolean open; // guarded by lock

    public void open() {
        synchronized (lock) {
            open = true;
            lock.notifyAll(); // wakes every waiter; each re-checks open after it gets the lock back
        }
    }

    public void await() throws InterruptedException {
        synchronized (lock) {
            while (!open) { // a loop, not an if: a wake-up is a hint to re-check, not a promise
                lock.wait();
            }
        }
    }

    // The timed form of the Javadoc idiom: recompute the time left after every wake-up, because a wake-up that finds
    // the gate still closed (a spurious one, or a notify for something else) must not restart the full timeout.
    public boolean await(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (lock) {
            while (!open) {
                long leftNanos = deadline - System.nanoTime();
                if (leftNanos <= 0) {
                    return false;
                }
                lock.wait(Math.max(1, leftNanos / 1_000_000)); // wait(0) would mean "forever"
            }
            return true;
        }
    }
}
