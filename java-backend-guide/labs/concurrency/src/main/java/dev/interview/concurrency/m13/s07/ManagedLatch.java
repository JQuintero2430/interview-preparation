package dev.interview.concurrency.m13.s07;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;

// Waits for a CountDownLatch in a way a ForkJoinPool can see (M13 §7). A worker blocked in a plain latch.await() still
// counts as running, so the pool adds no thread and the tasks queued behind it wait. Inside
// ForkJoinPool.managedBlock the pool may first activate or create a spare worker, up to its maximum pool size. On a
// thread that is not a ForkJoinPool worker it is a plain bounded await.
public final class ManagedLatch implements ForkJoinPool.ManagedBlocker {

    private final CountDownLatch latch;
    private final long deadlineNanos;

    private ManagedLatch(CountDownLatch latch, long deadlineNanos) {
        this.latch = latch;
        this.deadlineNanos = deadlineNanos;
    }

    // Returns true if the latch reached zero, false if the timeout elapsed first.
    public static boolean await(CountDownLatch latch, Duration timeout) throws InterruptedException {
        ManagedLatch blocker = new ManagedLatch(Objects.requireNonNull(latch), System.nanoTime() + timeout.toNanos());
        ForkJoinPool.managedBlock(blocker);
        return latch.getCount() == 0;
    }

    @Override
    public boolean isReleasable() {
        return latch.getCount() == 0 || remainingNanos() <= 0;
    }

    @Override
    public boolean block() throws InterruptedException {
        latch.await(remainingNanos(), TimeUnit.NANOSECONDS);
        return true; // released or timed out: either way no more blocking is needed
    }

    private long remainingNanos() {
        return deadlineNanos - System.nanoTime();
    }
}
