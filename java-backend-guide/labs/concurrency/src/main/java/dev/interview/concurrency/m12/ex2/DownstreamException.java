package dev.interview.concurrency.m12.ex2;

import java.io.Serial;

// Exercise 12.2: the downstream was called, under a permit, and failed; the cause is the downstream's own exception.
public final class DownstreamException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    DownstreamException(String request, Exception cause) {
        super("downstream failed for " + request, cause);
    }
}
