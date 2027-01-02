package dev.interview.concurrency.m13.ex3;

import java.time.Duration;

// Uploads a file in chunks (Ex13.3): one reader thread, N upload threads, and a bound of N + buffered chunks in
// memory that makes the reader wait when the uploads are slow. Failed uploads are retried on a scheduler, progress is
// made durable as the highest contiguous uploaded chunk, and a new pipeline on the same store resumes after it.
// stop() is a two-phase shutdown (M13 §2): stop reading, give the work in flight a grace period, then cancel what is
// left and wait for every thread to end. The class is a Facade; the parts are named for what they do.
public final class UploadPipeline {

    private final PipelineThreads threads;
    private final UploadExecutors executors;
    private final ChunkLedger ledger;
    private final ChunkReader reader;
    private final Thread readerThread;

    public UploadPipeline(ChunkSource source, ChunkUploader uploader, ProgressStore store, PipelineConfig config) {
        ProgressTracker progress = new ProgressTracker(store);
        this.threads = new PipelineThreads(config.name());
        this.executors = new UploadExecutors(config, threads);
        this.ledger = new ChunkLedger(config.maxInFlight(), progress);
        ChunkUploads uploads = new ChunkUploads(uploader, executors, config.retry(), ledger);
        this.reader = new ChunkReader(source, ledger, uploads, progress.resumeFrom());
        this.readerThread = threads.factory("reader").newThread(reader);
    }

    public void start() {
        readerThread.start();
    }

    // True once the whole file has been read and every chunk is settled (uploaded or failed for good).
    public boolean awaitCompletion(Duration bound) throws InterruptedException {
        return ledger.awaitQuiet(bound.toNanos());
    }

    // Phase 1 lets in-flight uploads and scheduled retries finish within `grace`; phase 2 cancels the rest and waits
    // up to `afterCancel` for the threads. Always call it, also after awaitCompletion: it is what ends the threads.
    // An interrupted caller cancels at once and gets the InterruptedException.
    public UploadReport stop(Duration grace, Duration afterCancel) throws InterruptedException {
        reader.stop();
        readerThread.interrupt();
        try {
            boolean quiet = ledger.awaitQuiet(grace.toNanos());
            if (!quiet) {
                executors.cancelAll();
            }
            executors.shutdown();
            boolean terminated = threads.joinAll(afterCancel);
            return ledger.report(!quiet, terminated);
        } catch (InterruptedException e) {
            executors.cancelAll();
            throw e;
        }
    }
}
