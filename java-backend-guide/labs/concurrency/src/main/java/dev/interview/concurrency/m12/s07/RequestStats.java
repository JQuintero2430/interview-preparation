package dev.interview.concurrency.m12.s07;

import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

// M12 §7: request statistics written by every request thread and read by a metrics scraper a few times a minute.
// Counts and sums are LongAdders, the maximum is a LongAccumulator, so concurrent writers spread their updates over
// cells instead of retrying a CAS on one shared variable.
public final class RequestStats {

    private final LongAdder requests = new LongAdder();
    private final LongAdder totalMicros = new LongAdder();
    // Latencies are never negative, so 0 is an identity for max over them.
    private final LongAccumulator maxMicros = new LongAccumulator(Long::max, 0L);

    public void record(long latencyMicros) {
        requests.increment();
        totalMicros.add(latencyMicros);
        maxMicros.accumulate(latencyMicros);
    }

    // Each value is read separately, so under concurrent writes the three numbers need not describe the same set of
    // requests. That is acceptable for statistics; it is not acceptable for an invariant.
    public Snapshot snapshot() {
        return new Snapshot(requests.sum(), totalMicros.sum(), maxMicros.get());
    }

    public record Snapshot(long requests, long totalMicros, long maxMicros) {}
}
