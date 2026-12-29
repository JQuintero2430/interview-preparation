package dev.interview.concurrency.m13.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.RunnableScheduledFuture;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class ScheduledPoolInsideTest {

    private static final ThreadFactory DAEMONS =
            Thread.ofPlatform().name("s06-inside-", 1).daemon().factory();

    @Test
    @DisplayName("M13 §6 · maximumPoolSize has no effect on a ScheduledThreadPoolExecutor: core threads only")
    void maximumPoolSizeHasNoEffect() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        CountDownLatch release = new CountDownLatch(1);
        try {
            assertThat(scheduler.getMaximumPoolSize()).isEqualTo(Integer.MAX_VALUE);
            scheduler.setMaximumPoolSize(4); // accepted, and ignored
            BlockingTask first = new BlockingTask(release);
            scheduler.schedule((Runnable) first, 0, TimeUnit.MILLISECONDS);
            scheduler.schedule((Runnable) new BlockingTask(release), 0, TimeUnit.MILLISECONDS);
            scheduler.schedule((Runnable) new BlockingTask(release), 0, TimeUnit.MILLISECONDS);
            first.awaitStarted();

            assertThat(scheduler.getMaximumPoolSize()).isEqualTo(4);
            assertThat(scheduler.getPoolSize()).isEqualTo(1);
            assertThat(scheduler.getQueue()).hasSize(2); // due, waiting for the only thread
            assertThatThrownBy(() -> new ScheduledThreadPoolExecutor(2, DAEMONS).setMaximumPoolSize(1))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("maximumPoolSize must be greater than or equal to corePoolSize");
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(scheduler);
        }
    }

    @Test
    @DisplayName("M13 §6 · execute and submit are schedules with a delay of zero, on the delayed work queue")
    void submitIsAScheduleOfZero() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        try {
            Future<String> future = scheduler.submit(() -> "now");

            assertThat(future).isInstanceOf(RunnableScheduledFuture.class);
            assertThat(future.get(10, TimeUnit.SECONDS)).isEqualTo("now");
            assertThat(scheduler.getQueue().getClass().getName())
                    .isEqualTo("java.util.concurrent.ScheduledThreadPoolExecutor$DelayedWorkQueue");
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M13 §6 · due tasks run in order of their trigger time, not of submission")
    void dueTasksRunInTriggerOrder() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        BlockingTask blocker = new BlockingTask();
        List<String> order = new CopyOnWriteArrayList<>();
        try {
            scheduler.execute(blocker);
            blocker.awaitStarted(); // the only thread is busy until every task below is due
            List<ScheduledFuture<?>> futures = new ArrayList<>();
            futures.add(scheduler.schedule(() -> order.add("c"), 30, TimeUnit.MILLISECONDS));
            futures.add(scheduler.schedule(() -> order.add("a"), 10, TimeUnit.MILLISECONDS));
            futures.add(scheduler.schedule(() -> order.add("b"), 20, TimeUnit.MILLISECONDS));
            awaitAllDue(futures);
            blocker.release();

            for (ScheduledFuture<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
            assertThat(order).containsExactly("a", "b", "c");
        } finally {
            blocker.release();
            Pools.shutdownAndAwait(scheduler);
        }
    }

    @Test
    @DisplayName("M13 §6 · a cancelled task stays in the queue until setRemoveOnCancelPolicy(true) or purge()")
    void cancelledTasksStayQueued() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        try {
            List<ScheduledFuture<?>> timeouts = scheduleTimeouts(scheduler, 1_000);
            timeouts.forEach(timeout -> timeout.cancel(false));

            assertThat(timeouts).allMatch(Future::isCancelled);
            assertThat(scheduler.getRemoveOnCancelPolicy()).isFalse();
            assertThat(scheduler.getQueue()).hasSize(1_000); // each one waits for its hour to pass
            scheduler.purge();
            assertThat(scheduler.getQueue()).isEmpty();

            scheduler.setRemoveOnCancelPolicy(true);
            scheduleTimeouts(scheduler, 1_000).forEach(timeout -> timeout.cancel(false));
            assertThat(scheduler.getQueue()).isEmpty();
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }

    private static List<ScheduledFuture<?>> scheduleTimeouts(ScheduledThreadPoolExecutor scheduler, int count) {
        List<ScheduledFuture<?>> timeouts = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            timeouts.add(scheduler.schedule(() -> {}, 1, TimeUnit.HOURS));
        }
        return timeouts;
    }

    private static void awaitAllDue(List<ScheduledFuture<?>> futures) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (futures.stream().anyMatch(f -> f.getDelay(TimeUnit.NANOSECONDS) > 0)) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("tasks never became due");
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
        }
    }
}
