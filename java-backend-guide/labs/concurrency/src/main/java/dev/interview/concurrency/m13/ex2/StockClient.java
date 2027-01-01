package dev.interview.concurrency.m13.ex2;

import java.util.concurrent.CompletableFuture;

// The inventory service (Ex13.2). Optional: without it the page says "availability unknown".
@FunctionalInterface
public interface StockClient {

    CompletableFuture<Stock> stock(String productId);
}
