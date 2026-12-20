package dev.interview.concurrency.m11.ex1;

import java.util.concurrent.atomic.AtomicReference;

// An UncaughtExceptionHandler that keeps the thread and the throwable it receives (criterion 5).
final class CapturingHandler implements Thread.UncaughtExceptionHandler {

    private final AtomicReference<Thread> thread = new AtomicReference<>();
    private final AtomicReference<Throwable> uncaught = new AtomicReference<>();

    @Override
    public void uncaughtException(Thread t, Throwable e) {
        thread.set(t);
        uncaught.set(e);
    }

    Thread thread() {
        return thread.get();
    }

    Throwable uncaught() {
        return uncaught.get();
    }
}
