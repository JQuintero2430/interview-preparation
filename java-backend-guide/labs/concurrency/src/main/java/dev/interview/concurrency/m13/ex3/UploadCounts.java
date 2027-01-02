package dev.interview.concurrency.m13.ex3;

// What happened to the chunks of one run (Ex13.3). Every chunk that was read ends in exactly one of uploaded,
// failed (its retries ran out) or cancelled (stop() gave up on it); retried counts the retries that were scheduled.
public record UploadCounts(long read, long uploaded, long retried, long failed, long cancelled) {

    public boolean addsUp() {
        return read == uploaded + failed + cancelled;
    }
}
