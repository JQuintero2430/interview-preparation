package dev.interview.concurrency.m13.ex4;

import java.util.Objects;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.LongAdder;

// Decorator over a rejection policy: counts every rejection, then lets the policy decide (by default AbortPolicy,
// which throws, so the caller fails fast). The count is the metric to alert on (M13 §4, §5).
public final class CountingRejectionHandler implements RejectedExecutionHandler {

    private final RejectedExecutionHandler policy;
    private final LongAdder rejected = new LongAdder();

    public CountingRejectionHandler() {
        this(new ThreadPoolExecutor.AbortPolicy());
    }

    public CountingRejectionHandler(RejectedExecutionHandler policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    @Override
    public void rejectedExecution(Runnable task, ThreadPoolExecutor pool) {
        rejected.increment();
        policy.rejectedExecution(task, pool);
    }

    public long rejected() {
        return rejected.sum();
    }
}
