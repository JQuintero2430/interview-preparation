package dev.interview.concurrency.m12.s11;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// M12 §11: a readiness gate for start-up warm-up steps (cache loads, connection checks). One thread per step runs it
// and counts the latch down in finally, so a step that throws still counts and the gate always opens; the failure is
// recorded instead, and the caller decides what "finished with failures" means. awaitFinished has a bound, so a step
// that hangs makes the caller time out rather than wait forever.
public final class WarmUpGate {

    private final CountDownLatch remaining;
    private final ConcurrentLinkedQueue<Throwable> failures = new ConcurrentLinkedQueue<>();

    private WarmUpGate(int steps) {
        this.remaining = new CountDownLatch(steps);
    }

    public static WarmUpGate start(List<? extends Runnable> steps) {
        WarmUpGate gate = new WarmUpGate(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            Runnable step = steps.get(i);
            Thread.ofPlatform().name("warm-up-" + i).daemon().start(() -> gate.run(step));
        }
        return gate;
    }

    // True when every step has finished (successfully or not) within the bound.
    public boolean awaitFinished(Duration bound) throws InterruptedException {
        return remaining.await(bound.toNanos(), TimeUnit.NANOSECONDS);
    }

    public boolean ready() {
        return remaining.getCount() == 0 && failures.isEmpty();
    }

    public List<Throwable> failures() {
        return List.copyOf(failures);
    }

    private void run(Runnable step) {
        try {
            step.run();
        } catch (RuntimeException | Error e) {
            failures.add(e);
        } finally {
            remaining.countDown(); // in finally: an exception must not leave the waiters stuck
        }
    }
}
