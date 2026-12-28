package dev.interview.concurrency.m11.s02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StartAndRunTest {

    @Test
    @DisplayName("M11 §2 · run() executes on the calling thread, start() on a new one")
    void runVersusStart() throws InterruptedException {
        String caller = Thread.currentThread().getName();

        assertThat(StartVsRun.nameSeenByRun()).isEqualTo(caller);
        assertThat(StartVsRun.nameSeenByStart()).isEqualTo("worker");

        Thread neverStarted = new Thread(() -> {});
        neverStarted.run();
        assertThat(neverStarted.getState()).isEqualTo(Thread.State.NEW);
    }

    @Test
    @DisplayName("M11 §2 · a second start() throws IllegalThreadStateException")
    void secondStartThrows() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        Thread running = Thread.ofPlatform().daemon(true).unstarted(() -> awaitQuietly(release));
        running.start();
        try {
            assertThatThrownBy(running::start).isInstanceOf(IllegalThreadStateException.class);
        } finally {
            release.countDown();
            running.join(Duration.ofSeconds(5).toMillis()); // join(long) waits for isAlive() to be false (HOUSE-39)
        }
        assertThat(running.isAlive()).isFalse();

        assertThatThrownBy(running::start).isInstanceOf(IllegalThreadStateException.class);
    }

    @Test
    @DisplayName("M11 §2 · a Thread with neither a target nor an overridden run() starts and ends")
    void emptyThreadEnds() throws InterruptedException {
        Thread empty = new Thread();

        empty.start();
        empty.join(Duration.ofSeconds(5));

        assertThat(empty.getState()).isEqualTo(Thread.State.TERMINATED);
    }

    @Test
    @DisplayName("M11 §2 · a FutureTask runs a Callable on a thread and returns its value or its exception wrapped in"
            + " ExecutionException")
    void futureTaskCarriesValueOrException() throws Exception {
        FutureTask<String> ok = CallableOnThread.startOnNewThread(
                "pricing", () -> "priced on " + Thread.currentThread().getName());
        FutureTask<String> failing = CallableOnThread.startOnNewThread("pricing-bad", () -> {
            throw new java.io.IOException("rate service down");
        });

        assertThat(ok.get(5, TimeUnit.SECONDS)).isEqualTo("priced on pricing");
        assertThatThrownBy(() -> failing.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(java.io.IOException.class)
                .hasMessage("rate service down");
    }

    @Test
    @DisplayName("M11 §2 · a Thread subclass runs its overridden run() on its own thread")
    void legacySubclassRuns() throws InterruptedException {
        LegacyReportThread report = new LegacyReportThread("monthly-report");

        report.start();
        report.join(Duration.ofSeconds(5));

        assertThat(report.ranOn()).isEqualTo("monthly-report");
    }

    @Test
    @DisplayName("M11 §2 · an unnamed platform thread is named Thread-N")
    void defaultName() {
        assertThat(new Thread(() -> {}).getName()).matches("Thread-\\d+");
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
