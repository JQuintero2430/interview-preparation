package dev.interview.concurrency.m13.ex2;

import java.util.List;
import java.util.concurrent.CompletableFuture;

// The review service (Ex13.2). Optional: without it the page shows no reviews.
@FunctionalInterface
public interface ReviewClient {

    CompletableFuture<List<Review>> reviews(String productId);
}
