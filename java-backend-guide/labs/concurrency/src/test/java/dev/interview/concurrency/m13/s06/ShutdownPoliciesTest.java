package dev.interview.concurrency.m13.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShutdownPoliciesTest {

    private static final ThreadFactory DAEMONS =
            Thread.ofPlatform().name("s06-shutdown-", 1).daemon().factory();

    @Test
    @DisplayName("M13 §6 · by default shutdown cancels periodic tasks and still runs delayed one-shot tasks")
    void defaults() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        ScheduledFuture<?> periodic = scheduler.scheduleAtFixedRate(() -> {}, 1, 1, TimeUnit.HOURS);
        ScheduledFuture<String> delayed = scheduler.schedule(() -> "ran after shutdown", 50, TimeUnit.MILLISECONDS);

        scheduler.shutdown();

        assertThat(periodic.isCancelled()).isTrue();
        assertThat(delayed.get(10, TimeUnit.SECONDS)).isEqualTo("ran after shutdown");
        assertThat(scheduler.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("M13 §6 · with executeExistingDelayedTasksAfterShutdown false, pending one-shot tasks are cancelled")
    void dropDelayedTasks() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        scheduler.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        ScheduledFuture<?> timeout = scheduler.schedule(() -> {}, 1, TimeUnit.HOURS);

        scheduler.shutdown();

        assertThat(timeout.isCancelled()).isTrue();
        assertThat(scheduler.awaitTermination(10, TimeUnit.SECONDS)).isTrue(); // not an hour
    }

    @Test
    @DisplayName("M13 §6 · with continueExistingPeriodicTasksAfterShutdown true, periodic runs go on until shutdownNow")
    void keepPeriodicTasks() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        scheduler.setContinueExistingPeriodicTasksAfterShutdownPolicy(true);
        AtomicInteger runs = new AtomicInteger();
        try {
            ScheduledFuture<?> heartbeat =
                    scheduler.scheduleAtFixedRate(runs::incrementAndGet, 0, 5, TimeUnit.MILLISECONDS);
            scheduler.shutdown();
            int atShutdown = runs.get();

            awaitAtLeast(runs, atShutdown + 3);
            assertThat(scheduler.isShutdown()).isTrue();
            assertThat(scheduler.isTerminated()).isFalse();
            assertThat(heartbeat.isDone()).isFalse();

            scheduler.shutdownNow();
            assertThat(scheduler.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }

    private static void awaitAtLeast(AtomicInteger counter, int value) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (counter.get() < value) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("counter stayed at " + counter.get());
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
        }
    }
}
