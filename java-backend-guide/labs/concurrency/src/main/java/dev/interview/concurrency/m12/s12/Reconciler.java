package dev.interview.concurrency.m12.s12;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

// M12 §12: the invariant check a totals job runs in production. Every account's balance must equal the sum of its
// journal entries; a mismatch is reported with both numbers, never corrected silently. Run it when writers are
// quiet (after the batch, or against a snapshot): a check that races with the writers reports noise.
public final class Reconciler {

    public record Mismatch(String account, long expected, long actual) {

        public long difference() {
            return expected - actual;
        }
    }

    private Reconciler() {}

    public static List<Mismatch> check(Journal journal, Ledger ledger) {
        Map<String, Long> expected = journal.expectedBalances();
        return expected.entrySet().stream()
                .map(e -> new Mismatch(e.getKey(), e.getValue(), ledger.balance(e.getKey())))
                .filter(m -> m.difference() != 0)
                .sorted(Comparator.comparing(Mismatch::account))
                .toList();
    }
}
