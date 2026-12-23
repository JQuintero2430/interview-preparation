package dev.interview.concurrency.m12.s04;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.LockSupport;

// M12 §4: two ways to move stock between two warehouses without deadlock.
// move() breaks the circular wait: every thread takes the lower id first, so no cycle of waiting threads can form.
// tryMove() breaks hold-and-wait: it never waits while holding a lock; when it cannot take both, it releases what it
// holds, backs off for a random time (so two movers do not retry in lock-step) and tries again until its budget ends.
public final class StockTransfers {

    private static final long MIN_BACKOFF_NANOS = Duration.ofMillis(1).toNanos() / 100; // 10 µs
    private static final long MAX_BACKOFF_NANOS = Duration.ofMillis(1).toNanos();

    private StockTransfers() {}

    public static void move(Warehouse from, Warehouse to, int units) throws InterruptedException {
        requirePositive(units);
        if (from == to) {
            return;
        }
        Warehouse first = lowerId(from, to);
        Warehouse second = first == from ? to : from;
        first.lock().lockInterruptibly();
        try {
            second.lock().lockInterruptibly();
            try {
                from.take(units);
                to.put(units);
            } finally {
                second.lock().unlock();
            }
        } finally {
            first.lock().unlock();
        }
    }

    // Returns false if both locks could not be taken within the budget; nothing has moved then.
    public static boolean tryMove(Warehouse from, Warehouse to, int units, Duration budget)
            throws InterruptedException {
        requirePositive(units);
        if (from == to) {
            return true;
        }
        long deadline = System.nanoTime() + budget.toNanos();
        while (!attempt(from, to, units)) {
            if (System.nanoTime() - deadline >= 0) {
                return false;
            }
            backOff();
        }
        return true;
    }

    private static boolean attempt(Warehouse from, Warehouse to, int units) {
        if (!from.lock().tryLock()) {
            return false;
        }
        try {
            if (!to.lock().tryLock()) {
                return false; // the finally below releases from's lock before anyone waits
            }
            try {
                from.take(units);
                to.put(units);
                return true;
            } finally {
                to.lock().unlock();
            }
        } finally {
            from.lock().unlock();
        }
    }

    private static void backOff() throws InterruptedException {
        LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(MIN_BACKOFF_NANOS, MAX_BACKOFF_NANOS));
        if (Thread.interrupted()) {
            throw new InterruptedException("interrupted while backing off");
        }
    }

    private static Warehouse lowerId(Warehouse a, Warehouse b) {
        if (a.id() == b.id()) {
            throw new IllegalArgumentException("two warehouses share id " + a.id() + ": no lock order between them");
        }
        return a.id() < b.id() ? a : b;
    }

    private static void requirePositive(int units) {
        if (units <= 0) {
            throw new IllegalArgumentException("units must be positive: " + units);
        }
    }
}
