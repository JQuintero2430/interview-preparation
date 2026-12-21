package dev.interview.concurrency.m11.ex3;

import java.util.Objects;
import java.util.function.Supplier;

// Exercise 11.3's solution: a lazily computed value, safe to share between threads (M11 §8, §9, §10). Double-checked
// locking on a volatile field that holds a private sentinel until the value exists, so null is an ordinary value. The
// supplier runs under the lock: at most one call at a time, and exactly one successful call. If it throws, the
// exception reaches the caller, nothing is stored, and the next get() calls the supplier again.
public final class Lazy<T> implements Supplier<T> {

    private static final Object UNSET = new Object(); // never escapes this class, so no supplier can return it

    private final Object lock = new Object();
    private Supplier<? extends T> supplier; // guarded by lock; dropped once the value is stored
    private volatile Object value = UNSET; // UNSET, or the value (possibly null) that the supplier returned

    public Lazy(Supplier<? extends T> supplier) {
        this.supplier = Objects.requireNonNull(supplier, "supplier");
    }

    @Override
    public T get() {
        Object result = value; // the one volatile read of the fast path
        return unwrap(result != UNSET ? result : initialize());
    }

    private Object initialize() {
        synchronized (lock) {
            Object result = value; // re-check: another thread may have stored it while this one waited
            if (result == UNSET) {
                result = supplier.get(); // may throw: value stays UNSET and a later get() retries
                value = result; // volatile write: publishes everything the supplier wrote
                supplier = null; // let whatever the supplier captured be garbage collected
            }
            return result;
        }
    }

    @SuppressWarnings("unchecked") // value only ever holds UNSET, which get() never returns, or a T from supplier
    private static <T> T unwrap(Object result) {
        return (T) result;
    }
}
