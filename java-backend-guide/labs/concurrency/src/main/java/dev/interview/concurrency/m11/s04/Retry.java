package dev.interview.concurrency.m11.s04;

import java.io.IOException;
import java.time.Duration;

// Retries an I/O call with a pause between attempts (M11 §4). It catches only IOException, so an
// InterruptedException, from the call or from the pause, propagates: a caller that is being cancelled must not keep
// retrying, and the declared exception tells every caller that this method can be cancelled.
public final class Retry {

    @FunctionalInterface
    public interface Attempt<T> {
        T call() throws IOException, InterruptedException;
    }

    private Retry() {}

    public static <T> T withPause(Attempt<T> attempt, int maxAttempts, Duration pause)
            throws IOException, InterruptedException {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        IOException last = null;
        for (int i = 1; i <= maxAttempts; i++) {
            try {
                return attempt.call();
            } catch (IOException e) {
                last = e;
            }
            if (i < maxAttempts) {
                Thread.sleep(pause); // throws InterruptedException at once if the thread is interrupted
            }
        }
        throw last;
    }
}
