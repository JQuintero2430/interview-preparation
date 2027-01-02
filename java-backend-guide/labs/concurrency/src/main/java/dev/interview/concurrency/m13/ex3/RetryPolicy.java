package dev.interview.concurrency.m13.ex3;

import java.time.Duration;

// How often and when a failed upload is tried again (Ex13.3): at most maxAttempts attempts in all, and a delay that
// doubles after each failure, starting at firstDelay. The delay is spent on the scheduler, never on an upload thread.
public record RetryPolicy(int maxAttempts, Duration firstDelay) {

    public RetryPolicy {
        if (maxAttempts < 1 || maxAttempts > 30) {
            throw new IllegalArgumentException("maxAttempts must be between 1 and 30: " + maxAttempts);
        }
        if (firstDelay.isNegative() || firstDelay.isZero()) {
            throw new IllegalArgumentException("firstDelay must be positive: " + firstDelay);
        }
    }

    boolean allowsAnotherAfter(int attempt) {
        return attempt < maxAttempts;
    }

    // attempt 1 failed → firstDelay; attempt 2 failed → 2 × firstDelay; and so on.
    Duration delayAfter(int attempt) {
        return firstDelay.multipliedBy(1L << (attempt - 1));
    }
}
