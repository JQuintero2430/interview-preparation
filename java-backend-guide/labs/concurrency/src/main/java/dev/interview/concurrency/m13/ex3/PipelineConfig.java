package dev.interview.concurrency.m13.ex3;

import java.util.Objects;

// The shape of one pipeline (Ex13.3): its thread-name prefix, N upload threads, and how many more chunks may wait
// in memory for an upload thread (buffered). At most uploaders + buffered chunks are in memory at once, whether
// they are queued, uploading or waiting for a retry.
public record PipelineConfig(String name, int uploaders, int buffered, RetryPolicy retry) {

    public PipelineConfig {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(retry, "retry");
        if (uploaders < 1 || buffered < 0) {
            throw new IllegalArgumentException("need uploaders ≥ 1 and buffered ≥ 0: " + uploaders + ", " + buffered);
        }
    }

    public int maxInFlight() {
        return uploaders + buffered;
    }
}
