package dev.interview.concurrency.m13.s09;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

// A CompletableFuture whose cancellation or timeout reaches the work (M13 §9). CompletableFuture.cancel(true) only
// completes the future: it has no handle on the thread running the supplier. Here the work is submitted as an
// ordinary task, whose Future can interrupt its thread, and the CompletableFuture cancels that Future as soon as it
// completes exceptionally (cancel, orTimeout, completeExceptionally). The work must still respond to interruption.
public final class InterruptibleFutures {

    private InterruptibleFutures() {}

    public static <T> CompletableFuture<T> supplyInterruptibly(Callable<? extends T> work, ExecutorService executor) {
        CompletableFuture<T> result = new CompletableFuture<>();
        Future<?> task = executor.submit(() -> run(work, result));
        result.whenComplete((value, failure) -> {
            if (failure != null) {
                task.cancel(true);
            }
        });
        return result;
    }

    private static <T> void run(Callable<? extends T> work, CompletableFuture<T> result) {
        try {
            result.complete(work.call());
        } catch (Throwable failure) { // every outcome must complete the future, or its callers wait forever
            result.completeExceptionally(failure);
        }
    }
}
