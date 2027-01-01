package dev.interview.concurrency.m13.ex1;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

// The handle BoundedExecutors returns (Ex13.1): the two ways to hand in work, one reading of the counters, and one
// way to stop. It keeps the ThreadPoolExecutor to itself, so no caller can resize it, swap its queue or replace its
// rejection handler, and every submission passes through the one counter the accounting in PoolStats needs.
public final class ManagedPool implements Executor {

    private final String name;
    private final ThreadPoolExecutor pool;
    private final CountingRejection rejections;
    private final LongAdder submitted = new LongAdder();

    ManagedPool(String name, ThreadPoolExecutor pool, CountingRejection rejections) {
        this.name = name;
        this.pool = pool;
        this.rejections = rejections;
    }

    // Counted before the pool sees the task, so a rejected task is a submission too.
    @Override
    public void execute(Runnable task) {
        submitted.increment();
        pool.execute(task);
    }

    public <T> Future<T> submit(Callable<T> task) {
        submitted.increment();
        return pool.submit(task);
    }

    public PoolStats snapshot() {
        return new PoolStats(
                name,
                submitted.sum(),
                pool.getPoolSize(),
                pool.getLargestPoolSize(),
                pool.getActiveCount(),
                pool.getQueue().size(),
                pool.getCompletedTaskCount(),
                rejections.rejected());
    }

    // The two-phase shutdown of M13 §2: no new work, a grace period for the running and queued tasks; then interrupt
    // the running ones, drain the queue, cancel the drained Futures so nobody waits on them forever, and give the
    // workers the same grace period to end.
    public ShutdownOutcome shutdownGracefully(Duration grace) {
        pool.shutdown();
        try {
            if (awaitTermination(grace)) {
                return ShutdownOutcome.inTime();
            }
            List<Runnable> neverStarted = stopNow();
            return new ShutdownOutcome(false, awaitTermination(grace), neverStarted);
        } catch (InterruptedException e) {
            List<Runnable> neverStarted = stopNow(); // our caller is being stopped: stop the pool, do not wait
            Thread.currentThread().interrupt();
            return new ShutdownOutcome(false, pool.isTerminated(), neverStarted);
        }
    }

    public String name() {
        return name;
    }

    private boolean awaitTermination(Duration grace) throws InterruptedException {
        return pool.awaitTermination(grace.toNanos(), TimeUnit.NANOSECONDS);
    }

    private List<Runnable> stopNow() {
        List<Runnable> neverStarted = pool.shutdownNow();
        for (Runnable task : neverStarted) {
            if (task instanceof Future<?> future) { // a submit()ted task: complete its Future as cancelled
                future.cancel(false);
            }
        }
        return neverStarted;
    }
}
