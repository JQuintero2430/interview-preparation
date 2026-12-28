package dev.interview.concurrency.m12.support;

import java.time.Duration;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

// Starts and ends the threads of module 12's tests (M12 plan §1). Every thread is a daemon, so a test that fails
// halfway cannot keep the surefire JVM alive, and every join has a bound, so a stuck thread fails the test instead
// of hanging the build. Read-only after SEC-M12-01.
public final class Threads {

    public static final Duration DEFAULT_BOUND = Duration.ofSeconds(10);

    private Threads() {}

    public static Thread startDaemon(String name, Runnable action) {
        return Thread.ofPlatform().name(name).daemon().start(action);
    }

    // Fails the test if any thread is still alive when the bound, shared by all of them, has passed.
    public static void joinAll(Duration bound, Thread... threads) throws InterruptedException {
        long deadline = System.nanoTime() + bound.toNanos();
        for (Thread thread : threads) {
            long left = deadline - System.nanoTime();
            if (left > 0) {
                // join(long) waits until isAlive() is false; join(Duration) returns as soon as the state is TERMINATED,
                // which HotSpot sets before it clears what isAlive() reads (HOUSE-39), so isAlive() after it can be
                // stale.
                thread.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(left)));
            }
            if (thread.isAlive()) {
                throw new AssertionError(
                        thread.getName() + " is still alive after " + bound + "; it is " + thread.getState());
            }
        }
    }

    public static void runConcurrently(int threads, Runnable action) throws InterruptedException {
        runConcurrently(threads, DEFAULT_BOUND, action);
    }

    // Releases all threads through one barrier, so they start the action together, joins them within the bound and
    // rethrows the first failure any of them hit.
    public static void runConcurrently(int threads, Duration bound, Runnable action) throws InterruptedException {
        CyclicBarrier start = new CyclicBarrier(threads);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread[] started = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            started[i] = startDaemon("worker-" + i, () -> runAfter(start, action, failure));
        }
        joinAll(bound, started);
        if (failure.get() != null) {
            throw new AssertionError("a worker failed", failure.get());
        }
    }

    private static void runAfter(CyclicBarrier start, Runnable action, AtomicReference<Throwable> failure) {
        try {
            start.await();
            action.run();
        } catch (Throwable e) {
            failure.compareAndSet(null, e);
        }
    }
}
