package dev.interview.concurrency.m11.s09;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

// M11 §9: a worker spins on a volatile stop flag. The test lets the loop run (and get compiled) for a bounded time,
// asserts that it does not stop by itself, then sets the flag from the test thread and asserts that the worker ends
// within a bound. Only the volatile version is run: a plain flag is allowed to loop forever (JLS §17.3).
class StopFlagTest {

    private static final Duration RUNS_ON_ITS_OWN = Duration.ofMillis(100);
    private static final Duration STOP_BOUND = Duration.ofSeconds(5);

    @RepeatedTest(20)
    @DisplayName("M11 §9 · a worker spinning on a volatile flag stops after another thread sets it")
    void volatileFlag_stopsTheWorker() throws InterruptedException {
        SpinningWorker worker = new SpinningWorker();
        Thread thread = Thread.ofPlatform().name("m11-s09-spinner").daemon().start(worker);
        try {
            assertThat(thread.join(RUNS_ON_ITS_OWN))
                    .as("still running before the stop request")
                    .isFalse();

            worker.requestStop();

            assertThat(thread.join(STOP_BOUND))
                    .as("stopped within %s of the request", STOP_BOUND)
                    .isTrue();
            assertThat(worker.rounds()).as("rounds, read after join").isPositive();
        } finally {
            worker.requestStop();
        }
    }
}
