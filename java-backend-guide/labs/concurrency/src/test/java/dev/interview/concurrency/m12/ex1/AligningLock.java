package dev.interview.concurrency.m12.ex1;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import dev.interview.concurrency.m12.support.Threads;
import java.io.Serial;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

// Test side: a ReentrantLock that, the first time it is acquired through lockInterruptibly, waits at a shared barrier
// until the other AligningLock has been acquired too. Two opposite naive transfers then each hold one lock before
// either asks for its second, so the deadlock forms on every run instead of by bad luck (M12 §4).
final class AligningLock extends ReentrantLock {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient CyclicBarrier bothHoldOne;
    private final AtomicBoolean aligned = new AtomicBoolean();

    AligningLock(CyclicBarrier bothHoldOne) {
        this.bothHoldOne = bothHoldOne;
    }

    @Override
    public void lockInterruptibly() throws InterruptedException {
        super.lockInterruptibly();
        if (aligned.compareAndSet(false, true)) {
            waitForTheOther();
        }
    }

    // Holding this lock, waits for the other thread to hold its own; on any failure leaves holding nothing.
    private void waitForTheOther() throws InterruptedException {
        try {
            bothHoldOne.await(Threads.DEFAULT_BOUND.toNanos(), NANOSECONDS);
        } catch (BrokenBarrierException | TimeoutException e) {
            unlock();
            throw new IllegalStateException("the other lock was never taken", e);
        } catch (InterruptedException e) {
            unlock();
            throw e;
        }
    }
}
