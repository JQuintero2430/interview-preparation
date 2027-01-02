package dev.interview.concurrency.m13.ex4;

import java.util.Objects;

// A failure of a void @Async method: no caller is left to receive it, so it is recorded with the method and the
// request it belonged to. Identifiers only, never the method's arguments (M13 §10, Security).
public record ReportFailure(String method, String requestId, String thread, Throwable failure) {

    public ReportFailure {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(thread, "thread");
        Objects.requireNonNull(failure, "failure");
    }
}
