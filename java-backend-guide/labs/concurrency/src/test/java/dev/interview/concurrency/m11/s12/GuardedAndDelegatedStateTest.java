package dev.interview.concurrency.m11.s12;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

// M11 §12: the two strategies for state that is shared and mutable. SpendingLimit guards its invariant with one lock;
// ViewCounts delegates to a ConcurrentHashMap whose merge is atomic. Both are asserted as invariants.
class GuardedAndDelegatedStateTest {

    private static final int THREADS = 8;
    private static final int ATTEMPTS = 1_000;
    private static final long LIMIT_CENTS = 5_000;

    @RepeatedTest(20)
    @DisplayName("M11 §12 · one lock per invariant: 8,000 one-cent charges against a 5,000-cent limit approve"
            + " exactly 5,000")
    void spendingLimit_neverApprovesMoreThanTheLimit() throws InterruptedException {
        SpendingLimit limit = new SpendingLimit(LIMIT_CENTS);

        List<Integer> approvedPerThread = Concurrently.run(THREADS, thread -> {
            int approved = 0;
            for (int i = 0; i < ATTEMPTS; i++) {
                if (limit.tryCharge(1)) {
                    approved++;
                }
            }
            return List.of(approved);
        });

        assertThat(approvedPerThread.stream().mapToInt(Integer::intValue).sum()).isEqualTo(LIMIT_CENTS);
        assertThat(limit.remainingCents()).isZero();
    }

    @RepeatedTest(20)
    @DisplayName(
            "M11 §12 · delegation: 8 threads recording 1,000 views each through ConcurrentHashMap.merge" + " lose none")
    void viewCounts_neverLoseAView() throws InterruptedException {
        ViewCounts counts = new ViewCounts();

        Concurrently.run(THREADS, thread -> {
            for (int i = 0; i < ATTEMPTS; i++) {
                counts.record("/home");
            }
            return List.of();
        });

        assertThat(counts.viewsOf("/home")).isEqualTo((long) THREADS * ATTEMPTS);
    }
}
