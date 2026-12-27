package dev.interview.concurrency.m12.ex3;

import java.util.concurrent.atomic.LongAdder;

// Exercise 12.3: what happened to every call to Memoizer.get. Each call is either a hit (served by an entry that was
// already there, finished or still loading) or a miss (this caller ran the loader); a miss whose loader threw or
// returned null is also a load failure. LongAdders, because every caller writes them and only a metrics scrape reads
// them (M12 §7); sum() is not an atomic snapshot while calls run, so the totals add up once the callers have finished.
public final class LoadMetrics {

    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();
    private final LongAdder loadFailures = new LongAdder();

    void hit() {
        hits.increment();
    }

    void miss() {
        misses.increment();
    }

    void loadFailed() {
        loadFailures.increment();
    }

    public Snapshot snapshot() {
        return new Snapshot(hits.sum(), misses.sum(), loadFailures.sum());
    }

    // misses is the number of loader runs; loadFailures is how many of them failed.
    public record Snapshot(long hits, long misses, long loadFailures) {

        public long calls() {
            return hits + misses;
        }
    }
}
