package dev.interview.concurrency.m13.ex3;

import java.util.concurrent.atomic.AtomicLong;

// The running counts of one pipeline (Ex13.3), written by the reader and the upload threads, read once by stop().
final class UploadTally {

    private final AtomicLong read = new AtomicLong();
    private final AtomicLong uploaded = new AtomicLong();
    private final AtomicLong retried = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    void read() {
        read.incrementAndGet();
    }

    void uploaded() {
        uploaded.incrementAndGet();
    }

    void retried() {
        retried.incrementAndGet();
    }

    void failed() {
        failed.incrementAndGet();
    }

    UploadCounts snapshot(long cancelled) {
        return new UploadCounts(read.get(), uploaded.get(), retried.get(), failed.get(), cancelled);
    }
}
