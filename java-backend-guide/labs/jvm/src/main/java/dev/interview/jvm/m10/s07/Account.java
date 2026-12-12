package dev.interview.jvm.m10.s07;

// A bank account whose transfer locks the source account's monitor, then the target's. Two transfers in opposite
// directions can each hold one monitor and wait for the other: the classic lock-ordering deadlock (module 12 owns
// the theory and the fixes; §7 uses it only to show what a thread dump reports).
public final class Account {

    private final String id;
    private long balance;

    public Account(String id, long balance) {
        this.id = id;
        this.balance = balance;
    }

    public String id() {
        return id;
    }

    public synchronized long balance() {
        return balance;
    }

    // afterFirstLock runs while this account's monitor is held, before the target's is requested.
    public void transferTo(Account target, long amount, Runnable afterFirstLock) {
        synchronized (this) {
            afterFirstLock.run();
            synchronized (target) {
                balance -= amount;
                target.balance += amount;
            }
        }
    }
}
