package dev.interview.concurrency.m11.s09;

// BROKEN on purpose (M11 §9): the §5 hit counter with its field declared volatile. Every read and write of count is
// now ordered and visible, but count++ is still a read, an add and a write, and nothing stops two threads from
// interleaving them, so increments are still lost. volatile gives visibility and ordering, not atomicity.
public final class VolatileCounter {

    private volatile int count;

    public void increment() {
        count++; // a volatile read, an add, a volatile write: another thread can write between the read and the write
    }

    public int get() {
        return count;
    }
}
