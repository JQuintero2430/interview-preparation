package dev.interview.concurrency.m11.s10;

// Receives prices from a PriceFeed (M11 §10).
@FunctionalInterface
public interface PriceListener {

    void onPrice(long priceInCents);
}
