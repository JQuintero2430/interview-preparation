package dev.interview.jvm.m09.s07;

import java.time.Duration;

// Bounded GC polling for §7. Reference processing, Cleaner actions and finalizers run on other threads after a
// collection, so each round requests a collection and then waits up to STEP for the observable effect; the
// waiting is the condition's own timed wait (a latch or ReferenceQueue.remove), never a sleep.
final class GcPolling {

    private static final int MAX_GC_REQUESTS = 20;
    private static final long STEP_MILLIS = 100;

    @FunctionalInterface
    interface TimedCondition {
        boolean await(long millis) throws InterruptedException;
    }

    private GcPolling() {}

    static boolean requestGcUntil(TimedCondition condition, Duration limit) throws InterruptedException {
        long deadline = System.nanoTime() + limit.toNanos();
        for (int i = 0; i < MAX_GC_REQUESTS && System.nanoTime() < deadline; i++) {
            System.gc();
            if (condition.await(STEP_MILLIS)) {
                return true;
            }
        }
        return false;
    }
}
