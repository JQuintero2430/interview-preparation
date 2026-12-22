package dev.interview.concurrency.m11.s12;

// The result of a checkout (§12): which order was charged, and how much. Immutable, like Order.
public record Receipt(String orderId, long totalCents) {}
