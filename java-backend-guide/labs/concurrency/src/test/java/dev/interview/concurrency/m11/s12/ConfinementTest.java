package dev.interview.concurrency.m11.s12;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

// M11 §12: thread confinement. Eight submitting threads record 1,000 keys each into a HashMap that only the tally's
// owner thread touches; the invariant is that every increment lands.
class ConfinementTest {

    private static final int SUBMITTERS = 8;
    private static final int RECORDS = 1_000;
    private static final Duration BOUND = Duration.ofSeconds(10);

    @RepeatedTest(20)
    @DisplayName("M11 §12 · a single-thread executor confines state: increments from many submitters all land")
    void confinedTally_everyRecordFromEverySubmitterIsCounted()
            throws InterruptedException, ExecutionException, TimeoutException {
        try (ConfinedTally tally = new ConfinedTally()) {
            Concurrently.run(SUBMITTERS, submitter -> {
                for (int i = 0; i < RECORDS; i++) {
                    tally.record(i % 2 == 0 ? "even" : "odd");
                }
                return List.of();
            });

            assertThat(tally.snapshot(BOUND))
                    .isEqualTo(Map.of("even", (long) SUBMITTERS * RECORDS / 2, "odd", (long) SUBMITTERS * RECORDS / 2));
        }
    }
}
