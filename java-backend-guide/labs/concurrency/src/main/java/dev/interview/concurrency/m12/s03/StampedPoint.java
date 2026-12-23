package dev.interview.concurrency.m12.s03;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.StampedLock;

// M12 §3: the StampedLock Javadoc's Point, as a vehicle position that a dispatcher reads far more often than the
// GPS feed moves it. Reads first try an optimistic read: copy the fields into locals, then validate the stamp. Only
// if a write happened in between (or is in progress) does the read fall back to a real read lock.
public final class StampedPoint {

    public record Coordinates(double x, double y) {}

    private final StampedLock lock;
    private final AtomicLong fallbackReads = new AtomicLong(); // how often the optimistic read failed
    private double x; // guarded by lock
    private double y; // guarded by lock

    public StampedPoint() {
        this(new StampedLock());
    }

    StampedPoint(StampedLock lock) { // tests pass a lock they can hold themselves
        this.lock = lock;
    }

    public void moveTo(double newX, double newY) {
        long stamp = lock.writeLock();
        try {
            x = newX;
            y = newY;
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    public Coordinates coordinates() {
        long stamp = lock.tryOptimisticRead(); // 0 if a writer holds the lock right now
        double currentX = x; // possibly racy reads: only copied, never acted on before validate
        double currentY = y;
        if (lock.validate(stamp)) { // no write since the stamp: the two copies belong together
            return new Coordinates(currentX, currentY);
        }
        fallbackReads.incrementAndGet();
        return readLocked();
    }

    public long fallbackReads() {
        return fallbackReads.get();
    }

    private Coordinates readLocked() {
        long stamp = lock.readLock();
        try {
            return new Coordinates(x, y);
        } finally {
            lock.unlockRead(stamp);
        }
    }
}
