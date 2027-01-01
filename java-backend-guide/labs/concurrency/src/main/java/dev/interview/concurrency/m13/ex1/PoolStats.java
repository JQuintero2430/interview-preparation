package dev.interview.concurrency.m13.ex1;

// One reading of a ManagedPool (Ex13.1). Every submission ends in exactly one of four places: running (active),
// waiting (queued), finished on a worker, successfully or not (completed), or refused (rejected, which includes the
// tasks a CALLER_RUNS pool handed back to their caller). The values are read one after another, not atomically,
// so the four add up to the submissions only while nothing in the pool moves: every task blocked, or the pool
// terminated (M13 §3).
public record PoolStats(
        String name,
        long submitted,
        int poolSize,
        int largestPoolSize,
        int active,
        int queued,
        long completed,
        long rejected) {

    public long accountedFor() {
        return active + queued + completed + rejected;
    }
}
