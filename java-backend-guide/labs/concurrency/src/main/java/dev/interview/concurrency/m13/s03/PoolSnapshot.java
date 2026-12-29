package dev.interview.concurrency.m13.s03;

import java.util.concurrent.ThreadPoolExecutor;

// One reading of a ThreadPoolExecutor's counters (M13 §3). Each getter takes the pool's main lock for itself, so the
// five values are not one atomic view: under load they are approximations, as the Javadoc says. They are exact only
// when nothing in the pool can move, for example while every task is blocked on a latch the reader controls.
public record PoolSnapshot(int poolSize, int activeCount, int queued, int largestPoolSize, long completedTasks) {

    public static PoolSnapshot of(ThreadPoolExecutor pool) {
        return new PoolSnapshot(
                pool.getPoolSize(),
                pool.getActiveCount(),
                pool.getQueue().size(),
                pool.getLargestPoolSize(),
                pool.getCompletedTaskCount());
    }
}
