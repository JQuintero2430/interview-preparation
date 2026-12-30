package dev.interview.concurrency.m13.s09;

import java.util.Objects;
import java.util.OptionalLong;

// The answer the caller always gets (M13 §9): a live price, or "unavailable" with a short, fixed reason code that is
// safe to show to a client (never the exception's message).
public record PriceQuote(String sku, OptionalLong cents, String reason) {

    public PriceQuote {
        Objects.requireNonNull(sku);
        Objects.requireNonNull(cents);
        Objects.requireNonNull(reason);
    }

    public static PriceQuote live(String sku, long cents) {
        return new PriceQuote(sku, OptionalLong.of(cents), "live");
    }

    public static PriceQuote unavailable(String sku, String reason) {
        return new PriceQuote(sku, OptionalLong.empty(), reason);
    }

    public boolean isLive() {
        return cents.isPresent();
    }
}
