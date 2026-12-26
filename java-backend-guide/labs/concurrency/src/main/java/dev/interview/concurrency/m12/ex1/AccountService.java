package dev.interview.concurrency.m12.ex1;

import java.time.Duration;
import java.util.Optional;

// Exercise 12.1's solution: moves money between two accounts while holding both accounts' locks, so no other
// transfer can see or change either balance halfway. How the locks are taken is the PairLocking's job (a Strategy);
// with GlobalOrderLocking no set of concurrent transfers can deadlock. Every exit, normal or exceptional, releases
// both locks through the try-with-resources block.
public final class AccountService {

    private final PairLocking locking;

    public AccountService(PairLocking locking) {
        this.locking = locking;
    }

    // Waits for both locks as long as it takes; an interrupt ends the wait with InterruptedException, nothing moved.
    public void transfer(Account from, Account to, long amountCents) throws InterruptedException {
        requirePositive(amountCents);
        try (HeldLocks held = locking.lockBoth(from, to)) {
            move(from, to, amountCents);
        }
    }

    // false when both locks could not be taken within the timeout; nothing has moved then.
    public boolean tryTransfer(Account from, Account to, long amountCents, Duration timeout)
            throws InterruptedException {
        requirePositive(amountCents);
        Optional<HeldLocks> locks = locking.tryLockBoth(from, to, timeout);
        if (locks.isEmpty()) {
            return false;
        }
        try (HeldLocks held = locks.get()) {
            move(from, to, amountCents);
        }
        return true;
    }

    // Called with both locks held. Both checks run before anything changes, so an InsufficientFundsException (or an
    // overflow of the destination) leaves both balances as they were. A transfer to the same account moves nothing.
    private static void move(Account from, Account to, long amountCents) {
        if (from == to) {
            return;
        }
        to.requireRoomFor(amountCents);
        from.withdraw(amountCents);
        to.deposit(amountCents);
    }

    private static void requirePositive(long amountCents) {
        if (amountCents <= 0) {
            throw new IllegalArgumentException("amount must be positive: " + amountCents);
        }
    }
}
