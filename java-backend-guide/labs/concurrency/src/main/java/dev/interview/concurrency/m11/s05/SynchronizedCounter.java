package dev.interview.concurrency.m11.s05;

// The same counter with the read-modify-write made atomic (M11 §5): both methods lock this object's monitor, so an
// increment runs whole before or after any other, and get() sees every increment that finished before it (§6, §8).
public final class SynchronizedCounter {

    private int count;

    public synchronized void increment() {
        count++;
    }

    public synchronized int get() {
        return count;
    }
}
