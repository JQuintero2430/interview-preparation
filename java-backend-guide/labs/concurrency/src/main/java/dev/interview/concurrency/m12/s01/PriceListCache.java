package dev.interview.concurrency.m12.s01;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

// The fix of the M12 §1 Production scenario: one refresh at a time, and a caller that cannot get the lock within
// maxWait gives up and serves the list it already has. A monitor cannot do this: a thread waiting to enter
// synchronized has no timeout (11 §6).
public final class PriceListCache {

    private final ReentrantLock refreshLock = new ReentrantLock();
    private final PriceListSource source;
    private final Duration maxWait;
    private volatile PriceList current;

    public PriceListCache(PriceListSource source, PriceList initial, Duration maxWait) {
        this.source = source;
        this.current = initial;
        this.maxWait = maxWait;
    }

    public PriceList current() {
        return current;
    }

    public PriceList refresh() throws InterruptedException {
        PriceList seen = current;
        if (!refreshLock.tryLock(maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
            return current; // someone else is still fetching: serve the stale list
        }
        try {
            if (current != seen) {
                return current; // another thread refreshed while this one waited
            }
            current = source.fetch();
            return current;
        } finally {
            refreshLock.unlock();
        }
    }
}
