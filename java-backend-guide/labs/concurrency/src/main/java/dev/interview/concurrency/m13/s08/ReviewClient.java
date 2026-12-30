package dev.interview.concurrency.m13.s08;

// A blocking client for the review service (M13 §8).
@FunctionalInterface
public interface ReviewClient {
    Rating rating(String productId);
}
