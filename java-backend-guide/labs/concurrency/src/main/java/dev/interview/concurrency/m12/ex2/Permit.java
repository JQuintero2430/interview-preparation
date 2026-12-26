package dev.interview.concurrency.m12.ex2;

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

// Exercise 12.2: one permit taken from a LimitedClient. close() gives it back exactly once, however many times it is
// called and from however many threads: the first caller wins the compare-and-set, every later call does nothing. A
// Semaphore cannot do that by itself, because it only counts and every release() adds a permit (M12 §11).
public final class Permit implements AutoCloseable {

    private final Semaphore permits;
    private final AtomicBoolean released = new AtomicBoolean();

    Permit(Semaphore permits) {
        this.permits = permits;
    }

    @Override
    public void close() {
        if (released.compareAndSet(false, true)) {
            permits.release();
        }
    }

    public boolean isReleased() {
        return released.get();
    }
}
