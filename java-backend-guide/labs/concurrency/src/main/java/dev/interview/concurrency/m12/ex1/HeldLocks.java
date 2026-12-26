package dev.interview.concurrency.m12.ex1;

import java.util.concurrent.locks.Lock;

// Exercise 12.1: the locks a PairLocking acquired, released by close() in the reverse order of acquisition, so a
// try-with-resources block cannot forget one or release them in the wrong order. One lock when both accounts are the
// same account. The holder is used by the thread that acquired the locks, and closed once.
public final class HeldLocks implements AutoCloseable {

    private final Lock first;
    private final Lock second; // null when only one lock was taken

    private HeldLocks(Lock first, Lock second) {
        this.first = first;
        this.second = second;
    }

    static HeldLocks of(Lock only) {
        return new HeldLocks(only, null);
    }

    static HeldLocks of(Lock first, Lock second) {
        return new HeldLocks(first, second);
    }

    @Override
    public void close() {
        try {
            if (second != null) {
                second.unlock();
            }
        } finally {
            first.unlock();
        }
    }
}
