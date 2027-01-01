package dev.interview.concurrency.m13.ex1;

// Told about every task that died on a worker thread (Ex13.1): a task handed to execute() that threw. It is the
// workers' UncaughtExceptionHandler, so it runs on the dying worker after the pool has already started its
// replacement. It must be quick; an exception thrown from it is ignored by the JVM and the report is lost.
// A submit()ted task's failure is not reported here: it is stored in its Future, which belongs to the caller.
@FunctionalInterface
public interface PoolListener {

    void taskFailed(String poolName, Thread worker, Throwable failure);
}
