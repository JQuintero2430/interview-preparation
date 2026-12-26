package dev.interview.concurrency.m12.ex1;

import java.util.concurrent.locks.ReentrantLock;

// Exercise 12.1: one account's balance, in cents, guarded by the account's own ReentrantLock. The id is unique and
// never changes, which is what lets GlobalOrderLocking use it as the lock order. withdraw and deposit are only for
// code that already holds the lock (AccountService, through a PairLocking); they check it instead of trusting it.
public final class Account {

    private final long id;
    private final ReentrantLock lock;
    private long balanceCents; // guarded by lock

    public Account(long id, long openingBalanceCents) {
        this(id, openingBalanceCents, new ReentrantLock());
    }

    // The lock is a parameter so a test can pass an instrumented ReentrantLock (or a fair one).
    Account(long id, long openingBalanceCents, ReentrantLock lock) {
        if (openingBalanceCents < 0) {
            throw new IllegalArgumentException("opening balance must not be negative: " + openingBalanceCents);
        }
        this.id = id;
        this.balanceCents = openingBalanceCents;
        this.lock = lock;
    }

    public long id() {
        return id;
    }

    public long balanceCents() {
        lock.lock();
        try {
            return balanceCents;
        } finally {
            lock.unlock();
        }
    }

    ReentrantLock lock() {
        return lock;
    }

    void withdraw(long amountCents) {
        requireHeld();
        if (amountCents > balanceCents) {
            throw new InsufficientFundsException(id, balanceCents, amountCents);
        }
        balanceCents -= amountCents;
    }

    void deposit(long amountCents) {
        requireHeld();
        balanceCents = Math.addExact(balanceCents, amountCents);
    }

    // Throws ArithmeticException if a deposit of this amount would overflow, without changing anything.
    void requireRoomFor(long amountCents) {
        requireHeld();
        Math.addExact(balanceCents, amountCents);
    }

    private void requireHeld() {
        if (!lock.isHeldByCurrentThread()) {
            throw new IllegalStateException("account " + id + " changed without holding its lock");
        }
    }
}
