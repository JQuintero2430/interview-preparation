package dev.interview.concurrency.m13.s11;

import java.util.Objects;

public record ThreadLocalSlot<T>(ThreadLocal<T> local) implements ContextSlot<T> {

    public ThreadLocalSlot {
        Objects.requireNonNull(local, "local");
    }

    @Override
    public T get() {
        return local.get();
    }

    @Override
    public void set(T value) {
        if (value == null) {
            local.remove();
            return;
        }
        local.set(value);
    }
}
