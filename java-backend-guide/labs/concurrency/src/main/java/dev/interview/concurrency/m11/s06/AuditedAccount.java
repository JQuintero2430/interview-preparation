package dev.interview.concurrency.m11.s06;

import java.util.ArrayList;
import java.util.List;

// The classic reentrancy case (M11 §6): a synchronized override calls the synchronized super method. Both lock the
// same object, this, so the call re-enters the monitor the thread already holds. Without reentrancy it would wait
// for itself forever.
public final class AuditedAccount extends Account {

    private final List<String> audit = new ArrayList<>();

    @Override
    public synchronized void deposit(long amount) {
        audit.add("deposit " + amount);
        super.deposit(amount); // same monitor, entered a second time
    }

    public synchronized List<String> audit() {
        return List.copyOf(audit);
    }
}
