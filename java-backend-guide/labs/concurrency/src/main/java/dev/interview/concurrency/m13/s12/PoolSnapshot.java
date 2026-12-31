package dev.interview.concurrency.m13.s12;

import java.util.concurrent.ThreadPoolExecutor;

// The first evidence for a stuck pool (M13 §12), read in one place: every thread active and work waiting behind them.
// The counts are approximate while tasks start and finish (ThreadPoolExecutor's Javadoc), so a dashboard reads
// them as a trend; a test reads them only while the tasks are held still.
public record PoolSnapshot(int poolSize, int active, int maximum, int queued, long completed) {

    public static PoolSnapshot of(ThreadPoolExecutor pool) {
        return new PoolSnapshot(
                pool.getPoolSize(),
                pool.getActiveCount(),
                pool.getMaximumPoolSize(),
                pool.getQueue().size(),
                pool.getCompletedTaskCount());
    }

    // No thread is free and work is waiting: new tasks now wait for a running task to finish.
    public boolean saturated() {
        return active >= maximum && queued > 0;
    }
}
