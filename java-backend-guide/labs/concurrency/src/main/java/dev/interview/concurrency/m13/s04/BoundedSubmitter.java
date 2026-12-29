package dev.interview.concurrency.m13.s04;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

// Back-pressure in front of an executor (M13 §4): at most maxInFlight tasks are queued or running at once. A producer
// that finds no permit waits (submit) or waits up to a bound and then gives up (trySubmit), instead of failing or
// filling an unbounded queue. With maxInFlight no larger than the pool's queue capacity the pool never has to reject:
// a worker gives its permit back before it is free to take the next task, so for a moment every permitted task may be
// waiting in the queue (threads plus capacity is not enough). Every permit is released exactly once: when the task
// ends, however it ends, or at once when the executor refuses the task (the leak of 12's Q12.29 is a permit that a
// failure path never gives back).
public final class BoundedSubmitter {

    private final Executor executor;
    private final Semaphore permits;

    public BoundedSubmitter(Executor executor, int maxInFlight) {
        if (maxInFlight < 1) {
            throw new IllegalArgumentException("maxInFlight must be at least 1: " + maxInFlight);
        }
        this.executor = Objects.requireNonNull(executor, "executor");
        this.permits = new Semaphore(maxInFlight);
    }

    // Blocks the producer until a permit is free: the producer slows to the pool's pace.
    public void submit(Runnable task) throws InterruptedException {
        permits.acquire();
        dispatch(task);
    }

    // Waits at most maxWait for a permit; false means the task was not accepted (shed it, or tell the client to retry).
    public boolean trySubmit(Runnable task, Duration maxWait) throws InterruptedException {
        if (!permits.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
            return false;
        }
        dispatch(task);
        return true;
    }

    public int availablePermits() {
        return permits.availablePermits();
    }

    private void dispatch(Runnable task) {
        try {
            executor.execute(() -> runAndRelease(task));
        } catch (RuntimeException rejected) {
            permits.release(); // the task will never run, so its permit must come back now
            throw rejected;
        }
    }

    private void runAndRelease(Runnable task) {
        try {
            task.run();
        } finally {
            permits.release();
        }
    }
}
