package dev.interview.concurrency.m13.s06;

import java.util.Objects;

// A periodic job that survives its own failures (M13 §6). A periodic task that throws is never run again, and the
// exception waits in a ScheduledFuture that nobody reads. Wrapping the body reports each failure with the job's name
// and returns normally, so the next run is scheduled. Errors (OutOfMemoryError and the like) are not caught: they
// still end the schedule and surface through the future.
public final class GuardedTask implements Runnable {

    @FunctionalInterface
    public interface FailureListener {
        void failed(String job, RuntimeException failure);
    }

    private final String job;
    private final Runnable body;
    private final FailureListener listener;

    public GuardedTask(String job, Runnable body, FailureListener listener) {
        this.job = Objects.requireNonNull(job);
        this.body = Objects.requireNonNull(body);
        this.listener = Objects.requireNonNull(listener);
    }

    @Override
    public void run() {
        try {
            body.run();
        } catch (RuntimeException failure) {
            listener.failed(job, failure);
        }
    }
}
