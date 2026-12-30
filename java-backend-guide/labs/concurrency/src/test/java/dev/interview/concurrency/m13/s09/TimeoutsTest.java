package dev.interview.concurrency.m13.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// What each timeout stops: the future, the caller's wait, never the work (M13 §9). Every wait is bounded; no test
// asserts how long anything took.
class TimeoutsTest {

    private static final Duration BOUND = Duration.ofSeconds(10);

    @RepeatedTest(5)
    @DisplayName("M13 §9 · orTimeout completes exceptionally with TimeoutException within its bound and the supplier"
            + " keeps running")
    void orTimeoutLeavesTheSupplierRunning() throws InterruptedException {
        ExecutorService pool = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("client-", 1).daemon().factory());
        try {
            BlockingTask call = new BlockingTask();
            CountDownLatch finished = new CountDownLatch(1);
            CompletableFuture<String> future = CompletableFuture.supplyAsync(
                    () -> {
                        call.run();
                        finished.countDown();
                        return "late answer";
                    },
                    pool);

            CompletableFuture<String> sameFuture = future.orTimeout(100, TimeUnit.MILLISECONDS);

            assertThat(sameFuture).isSameAs(future);
            assertThat(future).failsWithin(BOUND);
            assertThat(future.exceptionNow()).isExactlyInstanceOf(TimeoutException.class);
            assertThatThrownBy(future::join)
                    .isExactlyInstanceOf(CompletionException.class)
                    .hasCauseExactlyInstanceOf(TimeoutException.class);
            assertThatThrownBy(future::get)
                    .isExactlyInstanceOf(ExecutionException.class)
                    .hasCauseExactlyInstanceOf(TimeoutException.class);

            call.awaitStarted();
            assertThat(call.wasInterrupted()).isFalse();
            assertThat(finished.getCount()).isEqualTo(1);
            call.release();
            assertThat(finished.await(BOUND.toNanos(), TimeUnit.NANOSECONDS)).isTrue();
            assertThat(future.exceptionNow()).isExactlyInstanceOf(TimeoutException.class);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §9 · completeOnTimeout supplies the fallback, and the late result is dropped")
    void completeOnTimeoutSuppliesTheFallback() throws InterruptedException {
        ExecutorService pool = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("client-", 1).daemon().factory());
        try {
            BlockingTask call = new BlockingTask();
            CountDownLatch finished = new CountDownLatch(1);
            CompletableFuture<String> future = CompletableFuture.supplyAsync(
                            () -> {
                                call.run();
                                finished.countDown();
                                return "live";
                            },
                            pool)
                    .completeOnTimeout("cached", 100, TimeUnit.MILLISECONDS);

            assertThat(future).succeedsWithin(BOUND).isEqualTo("cached");
            call.release();
            assertThat(finished.await(BOUND.toNanos(), TimeUnit.NANOSECONDS)).isTrue();
            assertThat(future.join()).isEqualTo("cached");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §9 · a dependent's timeout does not reach the source: the source stays incomplete")
    void timeoutOnADependentLeavesTheSource() {
        CompletableFuture<String> source = new CompletableFuture<>();
        CompletableFuture<Integer> dependent = source.thenApply(String::length).orTimeout(50, TimeUnit.MILLISECONDS);

        assertThat(dependent).failsWithin(BOUND);
        assertThat(source).isNotDone();
        assertThat(source.complete("late")).isTrue();
    }

    @Test
    @DisplayName("M13 §9 · get(timeout) stops the caller's wait, not the future: it completes later")
    void timedGetOnlyStopsTheWait() {
        CompletableFuture<String> future = new CompletableFuture<>();

        assertThatThrownBy(() -> future.get(50, TimeUnit.MILLISECONDS)).isExactlyInstanceOf(TimeoutException.class);

        assertThat(future).isNotDone();
        future.complete("arrived");
        assertThat(future.join()).isEqualTo("arrived");
    }

    @Test
    @DisplayName("M13 §9 · delayedExecutor hands the task to the given executor after the delay")
    void delayedExecutorRunsOnTheGivenExecutor() throws InterruptedException {
        ExecutorService retries = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("retry-", 1).daemon().factory());
        try {
            CompletableFuture<String> retry = CompletableFuture.supplyAsync(
                    () -> Thread.currentThread().getName(),
                    CompletableFuture.delayedExecutor(50, TimeUnit.MILLISECONDS, retries));

            assertThat(retry).succeedsWithin(BOUND).isEqualTo("retry-1");
        } finally {
            Pools.shutdownAndAwait(retries);
        }
    }
}
