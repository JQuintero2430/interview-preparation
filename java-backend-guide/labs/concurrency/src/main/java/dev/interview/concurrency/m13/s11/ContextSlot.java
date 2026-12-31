package dev.interview.concurrency.m13.s11;

// One piece of thread-bound context (a ThreadLocal, the MDC, a security holder) that a snapshot can read and write.
public interface ContextSlot<T> {

    // The calling thread's value, or null when it has none.
    T get();

    // Installs the value on the calling thread; null removes whatever is there.
    void set(T value);
}
