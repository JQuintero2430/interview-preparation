package dev.interview.concurrency.m11.s09;

import java.util.Objects;

// Copy-on-write publication of an immutable snapshot through one volatile reference (M11 §9). The single reload thread
// builds a complete PriceRules and assigns it; request threads read the reference once and use that snapshot for the
// whole request. The volatile write happens-before every later read of the field (JLS §17.4.5), so a reader sees
// each new snapshot, and the versions it sees never go backwards.
public final class RulesRegistry {

    private volatile PriceRules current;

    public RulesRegistry(PriceRules initial) {
        current = Objects.requireNonNull(initial);
    }

    // Read once per request and keep the result: two calls may return two different snapshots.
    public PriceRules current() {
        return current;
    }

    // Called by one reload thread only. Two writers that each read current, derive a new snapshot and write it back
    // would be a read-modify-write and could lose a reload; that case needs AtomicReference (module 12).
    public void replace(PriceRules next) {
        current = Objects.requireNonNull(next);
    }
}
