package dev.interview.concurrency.m13.ex3;

import java.util.Objects;

// One upload attempt, and what follows it (Ex13.3): success settles the chunk; a failure either schedules the next
// attempt after the policy's delay or, when the attempts have run out, records the chunk as failed. The delay is a
// task on the scheduler, so the upload thread is free for other chunks while a retry waits. If stop() has shut the
// pools down, an attempt or a retry that can no longer be handed over leaves the chunk live, and stop() cancels it.
final class ChunkUploads {

    private final ChunkUploader uploader;
    private final UploadExecutors executors;
    private final RetryPolicy retry;
    private final ChunkLedger ledger;

    ChunkUploads(ChunkUploader uploader, UploadExecutors executors, RetryPolicy retry, ChunkLedger ledger) {
        this.uploader = Objects.requireNonNull(uploader);
        this.executors = executors;
        this.retry = retry;
        this.ledger = ledger;
    }

    void firstAttempt(Chunk chunk) {
        submit(chunk, 1);
    }

    private void submit(Chunk chunk, int attempt) {
        executors.execute(() -> attempt(chunk, attempt));
    }

    private void attempt(Chunk chunk, int attempt) {
        try {
            uploader.upload(chunk);
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt(); // stop() cancelled the run: no retry, the chunk stays live
            return;
        } catch (Exception failure) {
            afterFailure(chunk, attempt);
            return;
        }
        ledger.uploaded(chunk);
    }

    private void afterFailure(Chunk chunk, int attempt) {
        if (!retry.allowsAnotherAfter(attempt)) {
            ledger.failed(chunk);
            return;
        }
        if (executors.schedule(() -> submit(chunk, attempt + 1), retry.delayAfter(attempt))) {
            ledger.retrying();
        }
    }
}
