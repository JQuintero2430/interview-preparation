package dev.interview.concurrency.m13.ex4;

import java.util.Objects;

// The request's own context (Ex13.4): who asked, and the ID every log line of the request carries. An immutable
// value, so a snapshot can share it between threads safely (M13 §11).
public record RequestContext(String requestId, String userId) {

    // The MDC key the log pattern prints; the request filter puts the same ID there.
    public static final String MDC_KEY = "requestId";

    public RequestContext {
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(userId, "userId");
    }
}
