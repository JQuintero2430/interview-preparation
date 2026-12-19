package dev.interview.concurrency.m11.s12;

// "Synchronize" (M11 §12): shared mutable state with an invariant, 0 <= spentCents <= limitCents, guarded by one
// private lock on every read and every write. The check and the update of tryCharge run under the same lock, so two
// threads can never both pass the check for the last cent.
public final class SpendingLimit {

    private final Object lock = new Object();
    private final long limitCents;
    private long spentCents; // guarded by lock

    public SpendingLimit(long limitCents) {
        if (limitCents < 0) {
            throw new IllegalArgumentException("limitCents must not be negative: " + limitCents);
        }
        this.limitCents = limitCents;
    }

    public boolean tryCharge(long cents) {
        if (cents <= 0) {
            throw new IllegalArgumentException("cents must be positive: " + cents);
        }
        synchronized (lock) {
            if (spentCents + cents > limitCents) {
                return false;
            }
            spentCents += cents;
            return true;
        }
    }

    public long remainingCents() {
        synchronized (lock) { // a read needs the lock too, for visibility (M11 §6)
            return limitCents - spentCents;
        }
    }
}
