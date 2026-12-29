package dev.interview.concurrency.m13.s03;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// A ThreadPoolExecutor whose afterExecute hook reports every failed task (M13 §3), whichever way it was handed in:
// an execute()d task's exception arrives as afterExecute's Throwable; a submit()ted task's exception was caught by its
// FutureTask, so afterExecute receives null and the failure is read from the Future. This is the afterExecute example
// of the ThreadPoolExecutor Javadoc, written with Future.state() (Java 19) instead of a get() that can throw.
public class FailureReportingExecutor extends ThreadPoolExecutor {

    private final TaskFailureListener listener;

    public FailureReportingExecutor(
            int corePoolSize,
            int maximumPoolSize,
            Duration keepAlive,
            BlockingQueue<Runnable> queue,
            ThreadFactory threadFactory,
            TaskFailureListener listener) {
        super(
                corePoolSize,
                maximumPoolSize,
                keepAlive.toNanos(),
                TimeUnit.NANOSECONDS,
                queue,
                threadFactory,
                new ThreadPoolExecutor.AbortPolicy());
        this.listener = Objects.requireNonNull(listener, "listener");
    }

    @Override
    protected void afterExecute(Runnable task, Throwable thrown) {
        super.afterExecute(task, thrown); // nest correctly with other subclasses: super first
        Throwable failure = thrown != null ? thrown : failureInside(task);
        if (failure != null) {
            listener.onFailure(task, failure);
        }
    }

    // A submitted task is a FutureTask that has already completed when afterExecute runs. A cancelled task is not
    // reported: cancelling is the caller's decision, not a failure of the task.
    private static Throwable failureInside(Runnable task) {
        if (task instanceof Future<?> future && future.state() == Future.State.FAILED) {
            return future.exceptionNow();
        }
        return null;
    }
}
