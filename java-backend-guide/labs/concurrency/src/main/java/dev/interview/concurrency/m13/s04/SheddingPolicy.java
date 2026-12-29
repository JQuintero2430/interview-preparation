package dev.interview.concurrency.m13.s04;

import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.LongAdder;

// A rejection policy for work that may be dropped under overload, without the two faults of DiscardPolicy (M13 §4):
// every dropped task is counted, so the loss shows up on a dashboard, and a dropped submit()ted task is cancelled, so
// a caller waiting on its Future gets a CancellationException instead of waiting forever. The calling thread never
// runs the task and never blocks: shedding keeps the caller's latency independent of the pool's.
public final class SheddingPolicy implements RejectedExecutionHandler {

    private final LongAdder shed = new LongAdder();

    @Override
    public void rejectedExecution(Runnable task, ThreadPoolExecutor pool) {
        shed.increment();
        if (task instanceof Future<?> future) {
            future.cancel(false); // the task never started: completing its Future releases whoever waits on it
        }
    }

    public long shedCount() {
        return shed.sum();
    }
}
