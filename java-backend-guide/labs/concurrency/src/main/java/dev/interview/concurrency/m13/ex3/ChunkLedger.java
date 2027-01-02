package dev.interview.concurrency.m13.ex3;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// The book of every chunk in memory (Ex13.3). The reader takes a permit before it reads a chunk, and the permit comes
// back only when the chunk is settled: uploaded, or failed for good. A chunk waiting for a retry keeps its permit, so
// a retry storm cannot fill memory either. Each chunk is settled at most once: whoever removes it from `live` settles
// it, and stop() counts the chunks still live once every thread has ended as cancelled. `unsettled` drops only after
// a settlement has been recorded, so "quiet" never arrives while another thread is still saving progress.
final class ChunkLedger {

    private final Semaphore permits;
    private final ProgressTracker progress;
    private final UploadTally tally = new UploadTally();
    private final Map<Long, Chunk> live = new ConcurrentHashMap<>();
    private final Queue<Long> failedChunks = new ConcurrentLinkedQueue<>();
    private final AtomicInteger unsettled = new AtomicInteger();
    private final CountDownLatch quiet = new CountDownLatch(1); // reading has ended and nothing is live
    private volatile boolean readingDone;
    private volatile IOException readFailure;

    ChunkLedger(int maxInFlight, ProgressTracker progress) {
        this.permits = new Semaphore(maxInFlight);
        this.progress = progress;
    }

    // Back-pressure: the reader waits here while maxInFlight chunks are in memory.
    void awaitPermit() throws InterruptedException {
        permits.acquire();
    }

    // The read that took this permit produced no chunk (end of file, or a failure).
    void returnPermit() {
        permits.release();
    }

    void admit(Chunk chunk) {
        unsettled.incrementAndGet();
        live.put(chunk.index(), chunk);
        tally.read();
    }

    void retrying() {
        tally.retried();
    }

    void uploaded(Chunk chunk) {
        settle(chunk, () -> {
            tally.uploaded();
            progress.uploaded(chunk.index());
        });
    }

    void failed(Chunk chunk) {
        settle(chunk, () -> {
            tally.failed();
            failedChunks.add(chunk.index());
        });
    }

    void readFailed(IOException failure) {
        readFailure = failure;
    }

    void readingDone() {
        readingDone = true;
        signalIfQuiet();
    }

    boolean awaitQuiet(long nanos) throws InterruptedException {
        return quiet.await(nanos, TimeUnit.NANOSECONDS);
    }

    // Called by stop() after the threads have ended: whatever is still live was never settled.
    UploadReport report(boolean forced, boolean terminated) {
        long cancelled = live.keySet().stream()
                .filter(index -> live.remove(index) != null)
                .count();
        return new UploadReport(
                tally.snapshot(cancelled),
                List.copyOf(failedChunks),
                progress.lastContiguous(),
                forced,
                terminated,
                Optional.ofNullable(readFailure));
    }

    private void settle(Chunk chunk, Runnable record) {
        if (live.remove(chunk.index()) == null) {
            return; // already counted as cancelled by report(): a late answer after a forced stop
        }
        try {
            record.run();
        } finally {
            permits.release();
            unsettled.decrementAndGet();
            signalIfQuiet();
        }
    }

    private void signalIfQuiet() {
        if (readingDone && unsettled.get() == 0) {
            quiet.countDown();
        }
    }
}
