package dev.interview.concurrency.m11.s10;

import java.util.Objects;
import java.util.function.Supplier;

// BROKEN on purpose (M11 §10): double-checked locking as old articles wrote it, with a plain field. The lock still
// makes the factory run once, so a test that counts creations passes. The bug is on the fast path: the unsynchronized
// read has no happens-before edge to the writes inside the factory, so a thread can see a non-null reference to an
// object whose plain fields still read as their defaults; and the second read of the field in the return statement
// may even see null after the first saw the object (JLS §17.4.5). No test can show either reliably.
public final class BrokenLazyValue<T> {

    private final Object lock = new Object();
    private final Supplier<? extends T> factory;
    private T value; // missing volatile

    public BrokenLazyValue(Supplier<? extends T> factory) {
        this.factory = Objects.requireNonNull(factory);
    }

    public T get() {
        if (value == null) { // racy read 1
            synchronized (lock) {
                if (value == null) {
                    value = Objects.requireNonNull(factory.get(), "factory returned null");
                }
            }
        }
        return value; // racy read 2: a separate read that may see a different write than read 1
    }
}
