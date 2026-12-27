package dev.interview.concurrency.m12.ex4;

import java.util.concurrent.atomic.LongAdder;

// Exercise 12.4: what happened to the items producers offered. Every attempt is accepted or rejected (full until the
// timeout, or shut down); every accepted item is then processed, failed (handler threw, reported), or returned by
// shutdownNow, which the pipeline does not count because it hands those items back to the caller. LongAdders, because
// producers and consumers write them and only a metrics scrape reads them (M12 §7).
public final class PipelineMetrics {

    private final LongAdder accepted = new LongAdder();
    private final LongAdder rejected = new LongAdder();
    private final LongAdder processed = new LongAdder();
    private final LongAdder failed = new LongAdder();

    void accepted() {
        accepted.increment();
    }

    void rejected() {
        rejected.increment();
    }

    void processed() {
        processed.increment();
    }

    void failed() {
        failed.increment();
    }

    public Snapshot snapshot() {
        return new Snapshot(accepted.sum(), rejected.sum(), processed.sum(), failed.sum());
    }

    public record Snapshot(long accepted, long rejected, long processed, long failed) {}
}
