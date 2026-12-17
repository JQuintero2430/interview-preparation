package dev.interview.concurrency.m11.s05;

// A hit counter with a lost-update bug (M11 §5). count++ is three steps, a read, an add and a write, and nothing
// stops two threads from interleaving them, so two increments can store the same value and one of them is lost.
public final class RacyCounter {

    private int count;

    public void increment() {
        count++; // getfield, iconst_1, iadd, putfield: another thread can run between the read and the write
    }

    public int get() {
        return count;
    }
}
