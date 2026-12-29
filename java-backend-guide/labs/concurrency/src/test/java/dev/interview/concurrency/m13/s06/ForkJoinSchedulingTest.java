package dev.interview.concurrency.m13.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ForkJoinSchedulingTest {

    @Test
    @DisplayName("M13 §6 · in Java 25 a ForkJoinPool is a ScheduledExecutorService and runs a delayed task")
    void forkJoinPoolSchedules() throws Exception {
        ForkJoinPool pool = new ForkJoinPool(2);
        try {
            assertThat(ScheduledExecutorService.class.isAssignableFrom(ForkJoinPool.class))
                    .isTrue();
            ScheduledFuture<String> later = pool.schedule(() -> "later", 20, TimeUnit.MILLISECONDS);

            assertThat((Object) later).isInstanceOf(ForkJoinTask.class);
            assertThat(later.get(10, TimeUnit.SECONDS)).isEqualTo("later");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §6 · ForkJoinPool.submitWithTimeout cancels and interrupts a task that runs past its timeout")
    void submitWithTimeout() throws Exception {
        ForkJoinPool pool = new ForkJoinPool(2);
        BlockingTask neverReleased = new BlockingTask();
        try {
            ForkJoinTask<String> task = pool.submitWithTimeout(neverReleased, 50, TimeUnit.MILLISECONDS, null);

            neverReleased.awaitInterrupted();
            assertThatThrownBy(() -> task.get(10, TimeUnit.SECONDS)).isInstanceOf(CancellationException.class);
            assertThat(task.isCancelled()).isTrue();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §6 · CompletableFuture's delays and timeouts fire on the common pool's delay scheduler thread")
    void completableFutureTimersUseTheCommonPool() throws Exception {
        CompletableFuture<String> relayedBy = CompletableFuture.supplyAsync(
                () -> Thread.currentThread().getName(),
                CompletableFuture.delayedExecutor(10, TimeUnit.MILLISECONDS, Runnable::run));

        CompletableFuture<String> timeoutSeenBy = new CompletableFuture<>();
        CompletableFuture<String> neverAnswered = new CompletableFuture<>();
        neverAnswered.whenComplete((value, failure) -> timeoutSeenBy.complete(
                Thread.currentThread().getName() + " " + failure.getClass().getSimpleName()));
        neverAnswered.orTimeout(10, TimeUnit.MILLISECONDS);

        assertThat(relayedBy.get(10, TimeUnit.SECONDS)).isEqualTo("ForkJoinPool.commonPool-delayScheduler");
        assertThat(timeoutSeenBy.get(10, TimeUnit.SECONDS))
                .isEqualTo("ForkJoinPool.commonPool-delayScheduler " + TimeoutException.class.getSimpleName());
    }
}
