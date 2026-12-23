package dev.interview.concurrency.m12.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

// M12 §5: one CAS swaps a whole immutable record, so a reader never sees the two fields from different updates.
// Every writer records the same amount, which makes "sum == AMOUNT * count" true of every snapshot ever published.
class RunningTotalsTest {

    private static final long AMOUNT = 25;
    private static final int WRITERS = 4;
    private static final int PER_WRITER = 10_000;

    @RepeatedTest(20)
    @DisplayName("M12 §5 · an immutable two-field snapshot swapped by CAS is never seen half-updated")
    void readersNeverSeeAHalfUpdate() throws InterruptedException {
        RunningTotals totals = new RunningTotals();
        AtomicBoolean writersDone = new AtomicBoolean();
        AtomicLong snapshotsRead = new AtomicLong();
        AtomicLong inconsistent = new AtomicLong();
        Thread reader = Threads.startDaemon("reader", () -> {
            while (!writersDone.get()) {
                RunningTotals.Totals seen = totals.snapshot();
                snapshotsRead.incrementAndGet();
                if (seen.sum() != AMOUNT * seen.count()) {
                    inconsistent.incrementAndGet();
                }
            }
        });

        try {
            Threads.runConcurrently(WRITERS, () -> {
                for (int i = 0; i < PER_WRITER; i++) {
                    totals.record(AMOUNT);
                }
            });
        } finally {
            writersDone.set(true);
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, reader);

        assertThat(inconsistent.get()).isZero();
        assertThat(snapshotsRead.get()).isPositive();
        assertThat(totals.snapshot())
                .isEqualTo(new RunningTotals.Totals(WRITERS * PER_WRITER, AMOUNT * WRITERS * PER_WRITER));
    }
}
