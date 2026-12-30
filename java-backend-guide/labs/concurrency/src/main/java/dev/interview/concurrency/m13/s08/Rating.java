package dev.interview.concurrency.m13.s08;

// What the review service returns for a product id (M13 §8).
public record Rating(String productId, int reviewCount) {}
