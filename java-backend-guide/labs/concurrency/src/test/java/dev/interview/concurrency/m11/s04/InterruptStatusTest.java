package dev.interview.concurrency.m11.s04;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InterruptStatusTest {

    private static final Duration BOUND = Duration.ofSeconds(2);

    @Test
    @DisplayName("M11 §4 · Thread.interrupted() clears the status, isInterrupted() does not")
    void interruptedClearsIsInterruptedDoesNot() throws InterruptedException {
        boolean[] seen = new boolean[4];
        runOnThread(() -> {
            Thread me = Thread.currentThread();
            me.interrupt();
            seen[0] = me.isInterrupted();
            seen[1] = me.isInterrupted();
            seen[2] = Thread.interrupted();
            seen[3] = Thread.interrupted();
        });

        assertThat(seen).containsExactly(true, true, true, false);
    }

    @Test
    @DisplayName("M11 §4 · an interrupt before sleep makes sleep throw at once and clears the status")
    void interruptBeforeSleepThrowsAtOnce() throws InterruptedException {
        AtomicReference<InterruptedException> thrown = new AtomicReference<>();
        AtomicBoolean statusInCatch = new AtomicBoolean(true);
        long elapsed = runOnThread(() -> {
            Thread.currentThread().interrupt();
            try {
                Thread.sleep(Duration.ofHours(1));
            } catch (InterruptedException e) {
                thrown.set(e);
                statusInCatch.set(Thread.currentThread().isInterrupted());
            }
        });

        assertThat(thrown.get()).hasMessage("sleep interrupted");
        assertThat(statusInCatch).isFalse();
        assertThat(Duration.ofNanos(elapsed)).isLessThan(BOUND);
    }

    @Test
    @DisplayName("M11 §4 · in the JDK, an interrupt before start is recorded and the started thread sees it")
    void interruptBeforeStartIsRecorded() throws InterruptedException {
        AtomicBoolean seenInRun = new AtomicBoolean();
        Thread thread = Thread.ofPlatform()
                .name("interrupted-early")
                .daemon(true)
                .unstarted(() -> seenInRun.set(Thread.currentThread().isInterrupted()));

        thread.interrupt();
        assertThat(thread.isInterrupted()).isTrue();
        thread.start();
        thread.join(Duration.ofSeconds(5));

        assertThat(seenInRun).isTrue();
    }

    @Test
    @DisplayName("M11 §4 · restoring the flag lets the caller see the interrupt; swallowing hides it")
    void restoringTheFlagLetsTheCallerSeeIt() throws InterruptedException {
        AtomicInteger attempts = new AtomicInteger();
        AtomicBoolean failureReported = new AtomicBoolean();
        StockSyncTask restoring = new StockSyncTask(
                () -> {
                    attempts.incrementAndGet();
                    throw new IOException("inventory service unavailable");
                },
                stock -> {},
                e -> failureReported.set(true));
        Runnable swallowing = () -> {
            try {
                Thread.sleep(Duration.ofHours(1));
            } catch (InterruptedException e) {
                // swallowed: the request to stop is gone
            }
        };

        assertThat(statusAfterRunningInterrupted(restoring)).isTrue();
        assertThat(attempts).hasValue(1); // the pause after the first failure threw at once
        assertThat(failureReported).isFalse(); // a cancellation is not reported as a failure
        assertThat(statusAfterRunningInterrupted(swallowing)).isFalse();
    }

    // Runs the task on a fresh thread that is already interrupted, and returns the status the thread has afterwards.
    private static boolean statusAfterRunningInterrupted(Runnable task) throws InterruptedException {
        AtomicBoolean status = new AtomicBoolean();
        runOnThread(() -> {
            Thread.currentThread().interrupt();
            task.run();
            status.set(Thread.currentThread().isInterrupted());
        });
        return status.get();
    }

    private static long runOnThread(Runnable body) throws InterruptedException {
        long start = System.nanoTime();
        Thread thread = Thread.ofPlatform().name("m11-s04").daemon(true).start(body);
        assertThat(thread.join(Duration.ofSeconds(5))).isTrue();
        return System.nanoTime() - start;
    }
}
