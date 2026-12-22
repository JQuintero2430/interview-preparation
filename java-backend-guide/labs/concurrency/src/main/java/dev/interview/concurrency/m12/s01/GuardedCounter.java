package dev.interview.concurrency.m12.s01;

import java.util.concurrent.locks.ReentrantLock;

// The lock idiom of M12 §1: lock() as the last statement before try, unlock() as the first statement of finally.
// addTwice() calls add() while holding the lock: the hold count goes to 2 and back, as with a monitor.
public final class GuardedCounter {

    private final ReentrantLock lock = new ReentrantLock();
    private long value; // guarded by lock

    public void add(long delta) {
        lock.lock();
        try {
            value += delta;
        } finally {
            lock.unlock();
        }
    }

    public void addTwice(long delta) {
        lock.lock();
        try {
            add(delta); // re-enters: same owner, hold count 2
            add(delta);
        } finally {
            lock.unlock();
        }
    }

    public long value() {
        lock.lock(); // the read takes the lock too: unlock happens-before the next lock (§1)
        try {
            return value;
        } finally {
            lock.unlock();
        }
    }
}
