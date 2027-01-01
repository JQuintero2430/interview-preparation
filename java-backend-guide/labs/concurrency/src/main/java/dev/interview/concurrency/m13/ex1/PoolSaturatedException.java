package dev.interview.concurrency.m13.ex1;

import java.util.concurrent.RejectedExecutionException;

// Thrown by a REJECT pool that is full (Ex13.1). It is a RejectedExecutionException, so code written against the
// Executor contract still catches it, and it carries what an operator needs from the log line alone: which pool,
// how full, and how many rejections so far.
public final class PoolSaturatedException extends RejectedExecutionException {

    private final String poolName;
    private final int poolSize;
    private final int queued;
    private final long rejection;

    public PoolSaturatedException(String poolName, int poolSize, int maxPoolSize, int queued, long rejection) {
        super("pool %s is saturated: %d of %d threads, %d queued; rejection %d"
                .formatted(poolName, poolSize, maxPoolSize, queued, rejection));
        this.poolName = poolName;
        this.poolSize = poolSize;
        this.queued = queued;
        this.rejection = rejection;
    }

    public String poolName() {
        return poolName;
    }

    public int poolSize() {
        return poolSize;
    }

    public int queued() {
        return queued;
    }

    public long rejection() {
        return rejection;
    }
}
