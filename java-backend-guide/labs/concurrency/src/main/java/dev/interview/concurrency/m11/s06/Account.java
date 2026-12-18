package dev.interview.concurrency.m11.s06;

// Reentrancy and exceptions under one monitor (M11 §6). transfer() holds this object's lock and calls deposit(),
// which asks for the same lock again: the thread already owns it, so it re-enters instead of waiting for itself.
// withdraw() throws inside the synchronized method, and the JVM releases the lock on the way out.
public class Account {

    private long balance;

    public synchronized void deposit(long amount) {
        balance += amount;
    }

    public synchronized void withdraw(long amount) {
        if (amount > balance) {
            throw new IllegalArgumentException("insufficient funds: balance " + balance + ", requested " + amount);
        }
        balance -= amount;
    }

    public synchronized void transferTo(Account target, long amount) {
        withdraw(amount); // re-enters this object's monitor
        target.deposit(amount); // takes target's monitor while holding this one (lock ordering: §6, 12)
    }

    public synchronized long balance() {
        return balance;
    }
}
