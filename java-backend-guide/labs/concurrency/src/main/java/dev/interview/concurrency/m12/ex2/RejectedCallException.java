package dev.interview.concurrency.m12.ex2;

import java.io.Serial;
import java.time.Duration;

// Exercise 12.2: no permit became free within the caller's timeout, so the downstream was never called. It carries how
// long the caller was willing to wait and how long it actually waited, which is what a log line or a 503 needs.
public final class RejectedCallException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    private final Duration timeout;
    private final Duration waited;

    RejectedCallException(Duration timeout, Duration waited) {
        super("no permit within " + timeout + " (waited " + waited.toMillis() + " ms)");
        this.timeout = timeout;
        this.waited = waited;
    }

    public Duration timeout() {
        return timeout;
    }

    public Duration waited() {
        return waited;
    }
}
