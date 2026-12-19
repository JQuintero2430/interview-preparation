package dev.interview.concurrency.m11.s10;

import java.util.Objects;
import java.util.function.Supplier;

// Double-checked locking done right (M11 §10). The fast path is one volatile read into a local: a thread that reads a
// non-null reference sees the object fully built, because the volatile write that stored it happens-before that read
// (JLS §17.4.5). The slow path re-checks under the lock, so the factory runs once. The local variable means the field
// is read once on the fast path and the method returns what it checked.
public final class LazyValue<T> {

    private final Object lock = new Object();
    private final Supplier<? extends T> factory;
    private volatile T value;

    public LazyValue(Supplier<? extends T> factory) {
        this.factory = Objects.requireNonNull(factory);
    }

    public T get() {
        T result = value; // the one volatile read of the fast path
        return result != null ? result : initialize();
    }

    private T initialize() {
        synchronized (lock) {
            T result = value; // re-check: another thread may have created it while this one waited for the lock
            if (result == null) {
                result = Objects.requireNonNull(factory.get(), "factory returned null");
                value = result; // volatile write: publishes everything the factory wrote
            }
            return result;
        }
    }
}
