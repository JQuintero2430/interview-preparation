package dev.interview.concurrency.m12.s02;

import java.time.Duration;
import java.util.concurrent.locks.AbstractQueuedSynchronizer;

// M12 §2: 11 §7's one-shot Gate rebuilt on the AbstractQueuedSynchronizer, the way CountDownLatch is built. AQS
// keeps the queue, parks and wakes the threads; this class only says what its int state means (0 closed, 1 open)
// and when a shared acquire may succeed. It is the BooleanLatch of the AQS Javadoc with a timed await added.
public final class ReadyGate {

    private final Sync sync = new Sync();

    public void open() {
        sync.releaseShared(1); // sets the state, then AQS wakes the first waiter, which wakes the next, and so on
    }

    public boolean isOpen() {
        return sync.isOpen();
    }

    public void await() throws InterruptedException {
        sync.acquireSharedInterruptibly(1);
    }

    public boolean await(Duration timeout) throws InterruptedException {
        return sync.tryAcquireSharedNanos(1, timeout.toNanos());
    }

    // Shared mode: any number of threads may pass once the gate is open, so acquire never takes anything away.
    private static final class Sync extends AbstractQueuedSynchronizer {

        boolean isOpen() {
            return getState() != 0;
        }

        @Override
        protected int tryAcquireShared(int ignored) {
            return isOpen() ? 1 : -1; // negative: fail and queue; positive: pass, and the next waiter may pass too
        }

        @Override
        protected boolean tryReleaseShared(int ignored) {
            setState(1); // a volatile write: what the opener did before open() is visible to every thread let through
            return true; // true: wake the waiters
        }
    }
}
