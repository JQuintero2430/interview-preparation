package dev.interview.concurrency.m11.ex2;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// Test helper for Exercise 11.2: runs one buffer call on its own named daemon thread and keeps its result or the
// exception it threw, so a test can watch the thread's state while the call blocks and then read how the call ended.
final class Attempt<V> {

    static final Duration BOUND = Duration.ofSeconds(5);

    private final CompletableFuture<V> outcome = new CompletableFuture<>();
    private final Thread thread;

    private Attempt(String name, Callable<V> call) {
        thread = Thread.ofPlatform().name(name).daemon(true).unstarted(() -> run(call));
    }

    static <V> Attempt<V> start(String name, Callable<V> call) {
        Attempt<V> attempt = new Attempt<>(name, call);
        attempt.thread.start();
        return attempt;
    }

    Thread thread() {
        return thread;
    }

    boolean isDone() {
        return outcome.isDone();
    }

    // The call's result, or the exception it threw, waiting at most BOUND for it to end.
    V await() throws Exception {
        try {
            return outcome.get(BOUND.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw (Exception) e.getCause();
        } catch (TimeoutException e) {
            throw new AssertionError(thread.getName() + " still running after " + BOUND + ": " + thread.getState());
        }
    }

    private void run(Callable<V> call) {
        try {
            outcome.complete(call.call());
        } catch (Exception e) {
            outcome.completeExceptionally(e);
        }
    }
}
