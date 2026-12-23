package dev.interview.concurrency.m12.s06;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// M12 §6: a single-slot handoff from one producer to its consumers. The field is not volatile; every access goes
// through the VarHandle in release (write) and acquire (read) mode, which is enough to publish an object: a reader
// that sees the reference also sees every write the producer made before setRelease.
public final class Handoff<T> {

    private static final VarHandle VALUE;

    static {
        try {
            VALUE = MethodHandles.lookup().findVarHandle(Handoff.class, "value", Object.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @SuppressWarnings("unused") // accessed only through VALUE
    private T value;

    public void publish(T item) {
        VALUE.setRelease(this, item);
    }

    // Returns the published item, or null if nothing has been published yet.
    @SuppressWarnings("unchecked")
    public T poll() {
        return (T) VALUE.getAcquire(this);
    }
}
