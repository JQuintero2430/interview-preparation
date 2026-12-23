package dev.interview.concurrency.m12.s05;

import java.util.concurrent.atomic.AtomicReference;

// M12 §5: two numbers that must change together (how many orders, and their total), kept in one immutable record
// behind one AtomicReference. A writer builds the next record from the current one and swaps it in with a
// compare-and-set (updateAndGet), so a reader always gets a pair that belongs together: never the count of one
// update with the total of another.
public final class RunningTotals {

    public record Totals(long count, long sum) {

        static final Totals EMPTY = new Totals(0, 0);

        Totals plus(long amount) {
            return new Totals(count + 1, sum + amount);
        }
    }

    private final AtomicReference<Totals> current = new AtomicReference<>(Totals.EMPTY);

    public void record(long amount) {
        current.updateAndGet(totals -> totals.plus(amount)); // side-effect-free: it may run more than once
    }

    public Totals snapshot() {
        return current.get();
    }
}
