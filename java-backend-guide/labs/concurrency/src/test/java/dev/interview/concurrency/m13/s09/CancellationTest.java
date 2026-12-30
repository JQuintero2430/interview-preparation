package dev.interview.concurrency.m13.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// What cancel(true) does to a CompletableFuture, its dependents, its source and the running supplier (M13 §9).
class CancellationTest {

    private static final Duration BOUND = Duration.ofSeconds(10);

    @RepeatedTest(5)
    @DisplayName("M13 §9 · cancel(true) completes the future but does not interrupt the supplier")
    void cancelDoesNotInterrupt() throws InterruptedException {
        ExecutorService pool = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("client-", 1).daemon().factory());
        try {
            BlockingTask call = new BlockingTask();
            CountDownLatch finished = new CountDownLatch(1);
            CompletableFuture<String> future = CompletableFuture.supplyAsync(
                    () -> {
                        call.run();
                        finished.countDown();
                        return "answer nobody reads";
                    },
                    pool);
            call.awaitStarted();

            assertThat(future.cancel(true)).isTrue();

            assertThat(future.isCancelled()).isTrue();
            assertThat(future.state()).isEqualTo(Future.State.CANCELLED);
            assertThatThrownBy(future::join).isInstanceOf(CancellationException.class);
            assertThat(call.wasInterrupted()).isFalse();
            assertThat(finished.getCount()).isEqualTo(1);
            call.release();
            assertThat(finished.await(BOUND.toNanos(), TimeUnit.NANOSECONDS)).isTrue();
            assertThat(call.wasInterrupted()).isFalse();
            assertThat(future.isCancelled()).isTrue();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §9 · dependents of a cancelled future complete with a CompletionException wrapping the"
            + " CancellationException")
    void dependentsOfACancelledFuture() {
        CompletableFuture<String> source = new CompletableFuture<>();
        CompletableFuture<Integer> dependent = source.thenApply(String::length);

        source.cancel(true);

        assertThat(dependent.isCompletedExceptionally()).isTrue();
        assertThat(dependent.isCancelled()).isFalse();
        // exceptionNow() unwraps the CompletionException, and throws for the cancelled source itself.
        assertThat(dependent.exceptionNow()).isExactlyInstanceOf(CancellationException.class);
        assertThatThrownBy(source::exceptionNow).isExactlyInstanceOf(IllegalStateException.class);
        assertThatThrownBy(dependent::join)
                .isExactlyInstanceOf(CompletionException.class)
                .hasCauseExactlyInstanceOf(CancellationException.class);
    }

    @Test
    @DisplayName("M13 §9 · cancelling a dependent does not cancel its source")
    void cancellingADependentLeavesTheSource() {
        CompletableFuture<String> source = new CompletableFuture<>();
        CompletableFuture<Integer> dependent = source.thenApply(String::length);

        dependent.cancel(true);

        assertThat(source).isNotDone();
        source.complete("sku-1");
        assertThat(source.join()).isEqualTo("sku-1");
        assertThat(dependent.isCancelled()).isTrue();
    }

    @RepeatedTest(5)
    @DisplayName("M13 §9 · supplyInterruptibly turns cancel(true) into an interrupt of the running work")
    void supplyInterruptiblyInterruptsOnCancel() throws InterruptedException {
        ExecutorService pool = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("client-", 1).daemon().factory());
        try {
            BlockingTask call = new BlockingTask();
            CompletableFuture<String> future = InterruptibleFutures.supplyInterruptibly(call, pool);
            call.awaitStarted();

            future.cancel(true);

            call.awaitInterrupted();
            assertThat(future.isCancelled()).isTrue();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(5)
    @DisplayName("M13 §9 · supplyInterruptibly also interrupts the work when orTimeout fires")
    void supplyInterruptiblyInterruptsOnTimeout() throws InterruptedException {
        ExecutorService pool = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("client-", 1).daemon().factory());
        try {
            BlockingTask call = new BlockingTask();
            CompletableFuture<String> future =
                    InterruptibleFutures.supplyInterruptibly(call, pool).orTimeout(100, TimeUnit.MILLISECONDS);

            call.awaitInterrupted();
            assertThat(future.exceptionNow()).isInstanceOf(java.util.concurrent.TimeoutException.class);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §9 · supplyInterruptibly completes normally with the work's value or failure")
    void supplyInterruptiblyCompletes() throws InterruptedException {
        ExecutorService pool = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("client-", 1).daemon().factory());
        try {
            CompletableFuture<String> ok = InterruptibleFutures.supplyInterruptibly(() -> "price", pool);
            CompletableFuture<String> failed = InterruptibleFutures.supplyInterruptibly(
                    () -> {
                        throw new IllegalStateException("down");
                    },
                    pool);

            assertThat(ok).succeedsWithin(BOUND).isEqualTo("price");
            assertThat(failed).failsWithin(BOUND);
            assertThat(failed.exceptionNow())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("down");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }
}
