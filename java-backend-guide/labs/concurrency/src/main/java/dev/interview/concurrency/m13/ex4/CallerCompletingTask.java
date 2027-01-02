package dev.interview.concurrency.m13.ex4;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;

// A FutureTask that settles the caller's CompletableFuture however the task ends (Ex13.4). Because it is a
// Future, cancelling the task object also reaches the caller: a call dropped from the queue at shutdown completes
// the caller's future with a CancellationException instead of leaving it incomplete forever.
public final class CallerCompletingTask<T> extends FutureTask<T> {

    private final CompletableFuture<T> caller = new CompletableFuture<>();

    public CallerCompletingTask(Callable<T> work) {
        super(work);
    }

    public CompletableFuture<T> caller() {
        return caller;
    }

    // FutureTask calls done() once, after its state is final: ran, threw, or was cancelled (M13 §2).
    @Override
    protected void done() {
        switch (state()) {
            case SUCCESS -> caller.complete(resultNow());
            case FAILED -> caller.completeExceptionally(exceptionNow());
            case CANCELLED -> caller.cancel(false);
            case RUNNING -> throw new IllegalStateException("done() called before the task ended");
        }
    }
}
