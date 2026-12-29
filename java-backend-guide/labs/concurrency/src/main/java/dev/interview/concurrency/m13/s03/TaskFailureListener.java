package dev.interview.concurrency.m13.s03;

// Receives the failure of a task run by a FailureReportingExecutor (M13 §3). Called on the worker thread that ran
// the task, right after it, so it must be quick and must not throw: an exception here kills the worker.
@FunctionalInterface
public interface TaskFailureListener {

    void onFailure(Runnable task, Throwable failure);
}
