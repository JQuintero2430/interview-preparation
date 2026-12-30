package dev.interview.concurrency.m13.s09;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// Asks the pricing service for a price without ever failing the caller (M13 §9). Two timeouts with two jobs:
// - callTimeout is passed to the client, so the blocking call itself gives up and frees its pool thread;
// - deadline is the caller's budget (orTimeout): the future completes by then even if the call has not returned.
// handle() turns every outcome into a PriceQuote, after unwrapping the CompletionException.
public final class GuardedPriceService {

    private final PriceSource source;
    private final Executor executor;
    private final Duration callTimeout;
    private final Duration deadline;

    public GuardedPriceService(PriceSource source, Executor executor, Duration callTimeout, Duration deadline) {
        this.source = Objects.requireNonNull(source);
        this.executor = Objects.requireNonNull(executor);
        this.callTimeout = Objects.requireNonNull(callTimeout);
        this.deadline = Objects.requireNonNull(deadline);
    }

    public CompletableFuture<PriceQuote> price(String sku) {
        return CompletableFuture.supplyAsync(() -> fetch(sku), executor)
                .orTimeout(deadline.toNanos(), TimeUnit.NANOSECONDS)
                .handle((cents, failure) -> failure == null
                        ? PriceQuote.live(sku, cents)
                        : PriceQuote.unavailable(sku, reason(Failures.unwrap(failure))));
    }

    private long fetch(String sku) {
        try {
            return source.cents(sku, callTimeout);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        }
    }

    static String reason(Throwable cause) {
        return switch (cause) {
            case TimeoutException deadlinePassed -> "deadline";
            case UncheckedIOException io when io.getCause() instanceof HttpTimeoutException -> "call-timeout";
            default -> "error";
        };
    }
}
