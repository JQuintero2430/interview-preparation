package dev.interview.concurrency.m13.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Which thread runs a stage (M13 §9). Only the deterministic cases are asserted: the source already complete when
// the stage is added, or the stage added before a known thread completes the source. When completion and
// registration race, either thread may run it (the Javadoc's policy), so no test pins that case.
class StageThreadsTest {

    private static final Duration BOUND = Duration.ofSeconds(10);

    @RepeatedTest(20)
    @DisplayName("M13 §9 · a stage added to an already completed future runs on the caller")
    void completedSourceRunsOnCaller() {
        CompletableFuture<String> source = CompletableFuture.completedFuture("sku-1");

        CompletableFuture<String> stage =
                source.thenApply(sku -> Thread.currentThread().getName());

        assertThat(stage.join()).isEqualTo(Thread.currentThread().getName());
    }

    @RepeatedTest(20)
    @DisplayName("M13 §9 · a stage added before completion runs on the completing thread")
    void pendingSourceRunsOnCompleter() throws InterruptedException {
        CompletableFuture<String> source = new CompletableFuture<>();
        CompletableFuture<String> stage =
                source.thenApply(sku -> Thread.currentThread().getName());

        Thread completer = Thread.ofPlatform().name("completer").start(() -> source.complete("sku-1"));
        completer.join(BOUND);

        assertThat(stage).succeedsWithin(BOUND).isEqualTo("completer");
    }

    @RepeatedTest(20)
    @DisplayName("M13 §9 · thenApplyAsync without an executor runs on a ForkJoinPool worker, with an executor on that"
            + " executor's thread")
    void asyncStagesRunOnTheirExecutor() throws InterruptedException {
        ExecutorService pricing = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("pricing-", 1).daemon().factory());
        try {
            CompletableFuture<String> source = CompletableFuture.completedFuture("sku-1");

            CompletableFuture<String> onDefault =
                    source.thenApplyAsync(sku -> Thread.currentThread().getName());
            CompletableFuture<String> onPricing =
                    source.thenApplyAsync(sku -> Thread.currentThread().getName(), pricing);

            assertThat(onDefault).succeedsWithin(BOUND).asString().startsWith("ForkJoinPool.commonPool-worker-");
            assertThat(onPricing).succeedsWithin(BOUND).isEqualTo("pricing-1");
        } finally {
            Pools.shutdownAndAwait(pricing);
        }
    }

    @Test
    @DisplayName("M13 §9 · a non-async stage after an async one runs on the async stage's pool thread")
    void nonAsyncAfterAsyncRunsOnThePoolThread() throws InterruptedException {
        ExecutorService pricing = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("pricing-", 1).daemon().factory());
        try {
            CompletableFuture<Void> gate = new CompletableFuture<>();
            // The supplier waits for the gate, so the thenApply below is registered before the source completes.
            CompletableFuture<String> stage = CompletableFuture.supplyAsync(gate::join, pricing)
                    .thenApply(ignored -> Thread.currentThread().getName());
            gate.complete(null);

            assertThat(stage).succeedsWithin(BOUND).isEqualTo("pricing-1");
        } finally {
            Pools.shutdownAndAwait(pricing);
        }
    }

    @Test
    @DisplayName("M13 §9 · a subclass that overrides defaultExecutor moves every async stage without an executor")
    void defaultExecutorOverride() throws InterruptedException {
        ExecutorService pool = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("app-async-", 1).daemon().factory());
        try {
            AppFuture<String> source = new AppFuture<>(pool);
            CompletableFuture<String> stage = source.thenApplyAsync(
                            sku -> Thread.currentThread().getName())
                    .thenApplyAsync(
                            name -> name + " then " + Thread.currentThread().getName());
            source.complete("sku-1");

            assertThat(stage).isInstanceOf(AppFuture.class);
            assertThat(stage).succeedsWithin(BOUND).isEqualTo("app-async-1 then app-async-1");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName(
            "M13 §9 · when orTimeout fires, non-async dependents run on the common pool's delay scheduler" + " thread")
    void timeoutDependentsRunOnTheDelayScheduler() {
        AtomicReference<String> thread = new AtomicReference<>();
        CompletableFuture<String> neverAnswered = new CompletableFuture<>();
        CompletableFuture<String> fallback = neverAnswered
                .orTimeout(50, TimeUnit.MILLISECONDS)
                .exceptionally(error -> {
                    thread.set(Thread.currentThread().getName());
                    return "fallback";
                });

        assertThat(fallback).succeedsWithin(BOUND).isEqualTo("fallback");
        assertThat(thread.get()).isEqualTo("ForkJoinPool.commonPool-delayScheduler");
    }

    // The Javadoc's recipe for a different default executor: override newIncompleteFuture so that every dependent is
    // an AppFuture too, and defaultExecutor so that every …Async method without an executor uses the given pool.
    static final class AppFuture<T> extends CompletableFuture<T> {

        private final Executor executor;

        AppFuture(Executor executor) {
            this.executor = executor;
        }

        @Override
        public <U> CompletableFuture<U> newIncompleteFuture() {
            return new AppFuture<>(executor);
        }

        @Override
        public Executor defaultExecutor() {
            return executor;
        }
    }
}
