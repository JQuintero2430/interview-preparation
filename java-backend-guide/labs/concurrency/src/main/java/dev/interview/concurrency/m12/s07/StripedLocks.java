package dev.interview.concurrency.m12.s07;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

// M12 §7: lock striping for per-key locking. A fixed array of locks is shared by an unbounded set of keys: each key
// maps to one stripe by its hash, so operations on the same key always serialize, operations on keys of different
// stripes run in parallel, and no lock is ever created or removed per key.
public final class StripedLocks {

    private final ReentrantLock[] stripes;

    public StripedLocks(int minimumStripes) {
        if (minimumStripes < 1 || minimumStripes > 1 << 16) {
            throw new IllegalArgumentException("stripes must be between 1 and 65536: " + minimumStripes);
        }
        int size = Integer.highestOneBit(minimumStripes - 1) << 1;
        stripes = new ReentrantLock[Math.max(1, size)];
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new ReentrantLock();
        }
    }

    public int stripes() {
        return stripes.length;
    }

    public ReentrantLock lockFor(Object key) {
        return stripes[indexFor(key)];
    }

    public <T> T withLock(Object key, Supplier<T> action) {
        ReentrantLock lock = lockFor(key);
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    // Spreads the high bits into the low ones (as HashMap does), because the mask keeps only the low bits.
    private int indexFor(Object key) {
        int h = key.hashCode();
        return (h ^ (h >>> 16)) & (stripes.length - 1);
    }
}
