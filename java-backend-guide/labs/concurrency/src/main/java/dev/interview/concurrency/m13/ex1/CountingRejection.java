package dev.interview.concurrency.m13.ex1;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.LongAdder;

// The pool's RejectedExecutionHandler (Ex13.1): counts every task the pool refuses, then either refuses it for good
// (the pool is shut down) or hands it to the overflow strategy (the pool is full). Counting first means no strategy
// can forget to count, and a CALLER_RUNS task is counted before it runs, so a task that throws is counted too.
final class CountingRejection implements RejectedExecutionHandler {

    private final String poolName;
    private final OverflowStrategy strategy;
    private final LongAdder rejected = new LongAdder();

    CountingRejection(String poolName, OverflowStrategy strategy) {
        this.poolName = poolName;
        this.strategy = strategy;
    }

    @Override
    public void rejectedExecution(Runnable task, ThreadPoolExecutor pool) {
        rejected.increment();
        if (pool.isShutdown()) {
            // No strategy applies: running it on the caller would do work after the owner asked the pool to stop.
            throw new RejectedExecutionException("pool " + poolName + " is shut down");
        }
        strategy.overflow(task, pool, poolName, rejected.sum());
    }

    long rejected() {
        return rejected.sum();
    }
}
