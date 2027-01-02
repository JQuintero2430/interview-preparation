package dev.interview.concurrency.m13.ex3;

import java.io.IOException;

// Sends one chunk (Ex13.3): a blocking network call, made on an upload thread. It must be idempotent per index,
// because a restart uploads again every chunk after the recorded progress, including some that had already arrived.
// An implementation that is interrupted while it waits throws InterruptedException (or an InterruptedIOException).
@FunctionalInterface
public interface ChunkUploader {

    void upload(Chunk chunk) throws IOException, InterruptedException;
}
