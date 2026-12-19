package dev.interview.concurrency.m11.s12;

// Prices an order (M11 §12). The checkout services depend on this interface, so a test can put a slow price lookup
// between the steps of a checkout.
@FunctionalInterface
public interface Pricing {

    long totalOf(Order order);
}
