package dev.interview.concurrency.m13.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PeriodicFailureTest {

    private static final ThreadFactory DAEMONS =
            Thread.ofPlatform().name("s06-fail-", 1).daemon().factory();

    @Test
    @DisplayName("M13 §6 · a periodic task that throws stops and its future holds the exception")
    void aThrowingRunEndsTheSchedule() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        AtomicInteger runs = new AtomicInteger();
        try {
            ScheduledFuture<?> future = scheduler.scheduleAtFixedRate(
                    () -> {
                        if (runs.incrementAndGet() == 3) {
                            throw new IllegalStateException("feed unavailable");
                        }
                    },
                    0,
                    5,
                    TimeUnit.MILLISECONDS);

            assertThatThrownBy(() -> future.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("feed unavailable");
            assertThat(future.state()).isEqualTo(Future.State.FAILED);
            // The failed run was not put back: nothing is left to run, and no log line was written by the pool.
            assertThat(scheduler.getQueue()).isEmpty();
            assertThat(runs).hasValue(3);
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }

    @Test
    @DisplayName("M13 §6 · a GuardedTask reports the failure and the schedule keeps running")
    void aGuardedRunKeepsTheSchedule() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch fiveRuns = new CountDownLatch(5);
        List<String> failures = new CopyOnWriteArrayList<>();
        Runnable body = () -> {
            fiveRuns.countDown();
            if (runs.incrementAndGet() == 3) {
                throw new IllegalStateException("feed unavailable");
            }
        };
        try {
            ScheduledFuture<?> future = scheduler.scheduleAtFixedRate(
                    new GuardedTask("price-feed", body, (job, e) -> failures.add(job + ": " + e.getMessage())),
                    0,
                    5,
                    TimeUnit.MILLISECONDS);

            assertThat(fiveRuns.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(failures).containsExactly("price-feed: feed unavailable");
            assertThat(future.isDone()).isFalse();
            future.cancel(false);
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }
}
