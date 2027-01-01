package dev.interview.concurrency.m13.ex2;

import java.util.concurrent.CompletableFuture;

// The pricing service (Ex13.2). Critical: a page without a price cannot be shown.
@FunctionalInterface
public interface PriceClient {

    CompletableFuture<Price> price(String productId);
}
