package dev.interview.concurrency.m13.s10;

import java.util.concurrent.CompletableFuture;

// Where CapturingAsyncHandler reports the first failure it receives.
public class CapturedFailures {

    private final CompletableFuture<String> first = new CompletableFuture<>();

    void record(String failure) {
        first.complete(failure);
    }

    public CompletableFuture<String> first() {
        return first;
    }
}
