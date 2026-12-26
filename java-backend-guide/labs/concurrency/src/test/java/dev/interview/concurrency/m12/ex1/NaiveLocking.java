package dev.interview.concurrency.m12.ex1;

import java.time.Duration;
import java.util.Optional;

// Exercise 12.1's contrast, test side only: locks from, then to, in the caller's order. Two transfers in opposite
// directions can each hold one lock and wait for the other, which is the deadlock criterion 6 forces. Do not copy it.
final class NaiveLocking implements PairLocking {

    @Override
    public HeldLocks lockBoth(Account from, Account to) throws InterruptedException {
        from.lock().lockInterruptibly();
        boolean both = false;
        try {
            to.lock().lockInterruptibly(); // a transfer to the same account takes the same lock a second time
            both = true;
        } finally {
            if (!both) {
                from.lock().unlock();
            }
        }
        return HeldLocks.of(from.lock(), to.lock());
    }

    @Override
    public Optional<HeldLocks> tryLockBoth(Account from, Account to, Duration timeout) {
        throw new UnsupportedOperationException("the contrast only needs lockBoth");
    }
}
