package dev.interview.concurrency.m13.s08;

// A blocking client for the pricing service (M13 §8).
@FunctionalInterface
public interface PricingClient {
    Price price(String sku);
}
