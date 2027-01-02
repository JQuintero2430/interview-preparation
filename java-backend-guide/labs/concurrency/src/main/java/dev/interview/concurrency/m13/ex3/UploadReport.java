package dev.interview.concurrency.m13.ex3;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

// The result of stop() (Ex13.3): the counts, the chunks whose retries ran out, the progress that was made durable,
// whether stop() had to cancel work (forced), and whether every pipeline thread has ended (terminated).
public record UploadReport(
        UploadCounts counts,
        List<Long> failedChunks,
        long lastContiguous,
        boolean forced,
        boolean terminated,
        Optional<IOException> readFailure) {

    public UploadReport {
        failedChunks = List.copyOf(failedChunks);
    }
}
