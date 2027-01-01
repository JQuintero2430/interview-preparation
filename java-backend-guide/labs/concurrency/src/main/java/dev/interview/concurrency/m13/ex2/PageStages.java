package dev.interview.concurrency.m13.ex2;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;

// The only way ProductPageService adds a stage (Ex13.2): a Facade over CompletableFuture that applies one rule to
// every function of ours, instead of trusting each call site to remember it. Each stage is an ...Async stage on the
// page executor, so none runs on the thread that happened to complete its source: a downstream client's I/O thread,
// the caller, or the common pool's delay scheduler that fires orTimeout and completeOnTimeout (M13 §9). And each one
// tells the observer its name and its thread.
final class PageStages {

    private final Executor executor;
    private final PageObserver observer;

    PageStages(Executor executor, PageObserver observer) {
        this.executor = Objects.requireNonNull(executor);
        this.observer = Objects.requireNonNull(observer);
    }

    <T> CompletableFuture<T> supply(String stage, Supplier<T> fn) {
        return CompletableFuture.supplyAsync(
                () -> {
                    ran(stage);
                    return fn.get();
                },
                executor);
    }

    <T, R> CompletableFuture<R> map(CompletableFuture<T> source, String stage, Function<? super T, ? extends R> fn) {
        return source.thenApplyAsync(
                value -> {
                    ran(stage);
                    return fn.apply(value);
                },
                executor);
    }

    <T> CompletableFuture<T> recover(CompletableFuture<T> source, String stage, Function<Throwable, ? extends T> fn) {
        return source.exceptionallyAsync(
                failure -> {
                    ran(stage);
                    return fn.apply(failure);
                },
                executor);
    }

    <R> CompletableFuture<R> afterAll(String stage, Supplier<R> fn, CompletableFuture<?>... sources) {
        return CompletableFuture.allOf(sources)
                .thenApplyAsync(
                        ignored -> {
                            ran(stage);
                            return fn.get();
                        },
                        executor);
    }

    void whenDone(CompletableFuture<?> source, String stage, Runnable action) {
        source.whenCompleteAsync(
                (value, failure) -> {
                    ran(stage);
                    action.run();
                },
                executor);
    }

    private void ran(String stage) {
        observer.stageRan(stage, Thread.currentThread());
    }
}
