package dev.interview.concurrency.m12.ex2;

import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicReference;

// Test side: starts N daemon caller threads that begin together at one barrier, joins them within a bound and rethrows
// the first failure. It decides "still alive" from Thread.join(Duration)'s own result rather than isAlive() after the
// join (the HOUSE-39 note on Threads.joinAll).
final class Callers {

    @FunctionalInterface
    interface Body {
        void run(int caller) throws Exception;
    }

    private Callers() {}

    static void run(int callers, Duration bound, Body body) throws InterruptedException {
        CyclicBarrier start = new CyclicBarrier(callers);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread[] threads = new Thread[callers];
        for (int i = 0; i < callers; i++) {
            int caller = i;
            threads[i] = Threads.startDaemon("caller-" + i, () -> runAfter(start, caller, body, failure));
        }
        long deadline = System.nanoTime() + bound.toNanos();
        for (Thread thread : threads) {
            Duration left = Duration.ofNanos(Math.max(1, deadline - System.nanoTime()));
            if (!thread.join(left)) {
                throw new AssertionError(thread.getName() + " is still running after " + bound);
            }
        }
        if (failure.get() != null) {
            throw new AssertionError("a caller failed", failure.get());
        }
    }

    private static void runAfter(CyclicBarrier start, int caller, Body body, AtomicReference<Throwable> failure) {
        try {
            start.await();
            body.run(caller);
        } catch (Throwable e) {
            failure.compareAndSet(null, e);
        }
    }
}
