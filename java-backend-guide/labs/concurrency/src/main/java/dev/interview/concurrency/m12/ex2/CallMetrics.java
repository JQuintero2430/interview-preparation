package dev.interview.concurrency.m12.ex2;

import java.util.concurrent.atomic.LongAdder;

// Exercise 12.2: what happened to every call through a LimitedClient. Each attempt ends in exactly one of the three
// counters. They are LongAdders because every caller updates them and nobody reads them on the hot path (M12 §7);
// sum() is not an atomic snapshot while updates run, so the totals add up exactly only once the callers have finished.
public final class CallMetrics {

    private final LongAdder succeeded = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final LongAdder rejected = new LongAdder();

    void succeeded() {
        succeeded.increment();
    }

    void failed() {
        failed.increment();
    }

    void rejected() {
        rejected.increment();
    }

    public Snapshot snapshot() {
        return new Snapshot(succeeded.sum(), failed.sum(), rejected.sum());
    }

    // succeeded: the downstream returned; failed: it was called and threw; rejected: it was never called.
    public record Snapshot(long succeeded, long failed, long rejected) {

        public long attempts() {
            return succeeded + failed + rejected;
        }
    }
}
