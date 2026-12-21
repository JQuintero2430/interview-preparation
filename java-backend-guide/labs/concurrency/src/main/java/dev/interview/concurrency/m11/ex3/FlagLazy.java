package dev.interview.concurrency.m11.ex3;

import java.util.Objects;
import java.util.function.Supplier;

// Exercise 11.3's alternative: the same contract as Lazy with a volatile flag instead of a sentinel. The value lives in
// a plain field and is safe to read only because it is written before the volatile write of the flag and read after a
// volatile read that saw true (JLS §17.4.5): the value's visibility piggybacks on the flag's edge. Swapping the two
// writes in initialize() would break it, and no test could show that.
public final class FlagLazy<T> implements Supplier<T> {

    private final Object lock = new Object();
    private final Supplier<? extends T> supplier;
    private T value; // written once, under lock, before initialized; read only after initialized was seen true
    private volatile boolean initialized;

    public FlagLazy(Supplier<? extends T> supplier) {
        this.supplier = Objects.requireNonNull(supplier, "supplier");
    }

    @Override
    public T get() {
        if (!initialized) { // volatile read
            initialize();
        }
        return value; // plain read, ordered after the volatile read that saw true, or after this thread's own lock
    }

    private void initialize() {
        synchronized (lock) {
            if (!initialized) {
                value = supplier.get(); // may throw: the flag stays false and a later get() retries
                initialized = true; // the volatile write must come after the value is stored
            }
        }
    }
}
