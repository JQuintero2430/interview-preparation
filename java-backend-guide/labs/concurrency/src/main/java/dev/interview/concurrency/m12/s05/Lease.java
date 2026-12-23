package dev.interview.concurrency.m12.s05;

import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;

// M12 §5: a lease whose release action must run exactly once, however many threads call release(). The state is a
// volatile int field of the lease itself, updated through one static AtomicIntegerFieldUpdater shared by every
// lease, so each lease carries an int instead of a reference to a separate AtomicInteger object.
public final class Lease {

    private static final int HELD = 0;
    private static final int RELEASED = 1;
    private static final AtomicIntegerFieldUpdater<Lease> STATE =
            AtomicIntegerFieldUpdater.newUpdater(Lease.class, "state");

    private final Runnable onRelease;
    private volatile int state = HELD;

    public Lease(Runnable onRelease) {
        this.onRelease = onRelease;
    }

    // Returns true for the one call that released the lease; every other call, concurrent or later, returns false.
    public boolean release() {
        if (!STATE.compareAndSet(this, HELD, RELEASED)) {
            return false;
        }
        onRelease.run();
        return true;
    }

    public boolean isReleased() {
        return state == RELEASED;
    }
}
