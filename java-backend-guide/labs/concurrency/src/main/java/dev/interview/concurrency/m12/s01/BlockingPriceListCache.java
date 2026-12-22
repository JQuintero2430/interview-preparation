package dev.interview.concurrency.m12.s01;

import java.util.concurrent.locks.ReentrantLock;

// The anti-pattern of the M12 §1 Production scenario: refresh() takes the lock with lock(), so while one thread
// waits for the remote fetch, every other caller of refresh() parks behind it, cannot time out and cannot be
// interrupted out of the wait.
public final class BlockingPriceListCache {

    private final ReentrantLock refreshLock = new ReentrantLock();
    private final PriceListSource source;
    private volatile PriceList current;

    public BlockingPriceListCache(PriceListSource source, PriceList initial) {
        this.source = source;
        this.current = initial;
    }

    public PriceList current() {
        return current;
    }

    public PriceList refresh() {
        PriceList seen = current;
        refreshLock.lock(); // waits as long as the fetch in progress takes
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
