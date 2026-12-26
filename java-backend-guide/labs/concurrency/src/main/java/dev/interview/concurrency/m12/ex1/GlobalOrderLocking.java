package dev.interview.concurrency.m12.ex1;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

// Exercise 12.1's lock order: whatever the direction of the transfer, the account with the lower id is locked first.
// Every thread climbs the same staircase, so no cycle of waiting threads can form (M12 §4), and a thread may wait for
// its second lock while holding the first. A transfer to the same account takes that account's lock once.
public final class GlobalOrderLocking implements PairLocking {

    @Override
    public HeldLocks lockBoth(Account from, Account to) throws InterruptedException {
        if (from == to) {
            from.lock().lockInterruptibly();
            return HeldLocks.of(from.lock());
        }
        Ordered pair = Ordered.of(from, to);
        pair.first().lockInterruptibly();
        boolean both = false;
        try {
            pair.second().lockInterruptibly();
            both = true;
        } finally {
            if (!both) {
                pair.first().unlock(); // interrupted while waiting for the second: leave holding nothing
            }
        }
        return HeldLocks.of(pair.first(), pair.second());
    }

    @Override
    public Optional<HeldLocks> tryLockBoth(Account from, Account to, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        if (from == to) {
            return from.lock().tryLock(timeout.toNanos(), NANOSECONDS)
                    ? Optional.of(HeldLocks.of(from.lock()))
                    : Optional.empty();
        }
        Ordered pair = Ordered.of(from, to);
        if (!pair.first().tryLock(timeout.toNanos(), NANOSECONDS)) {
            return Optional.empty();
        }
        boolean both = false;
        try {
            // What is left of the budget; zero or less means "do not wait at all".
            both = pair.second().tryLock(deadline - System.nanoTime(), NANOSECONDS);
        } finally {
            if (!both) {
                pair.first().unlock();
            }
        }
        return both ? Optional.of(HeldLocks.of(pair.first(), pair.second())) : Optional.empty();
    }

    // The two locks of a transfer between different accounts, lower id first.
    private record Ordered(ReentrantLock first, ReentrantLock second) {

        static Ordered of(Account a, Account b) {
            if (a.id() == b.id()) {
                throw new IllegalArgumentException("two accounts share id " + a.id() + ": no lock order between them");
            }
            return a.id() < b.id() ? new Ordered(a.lock(), b.lock()) : new Ordered(b.lock(), a.lock());
        }
    }
}
