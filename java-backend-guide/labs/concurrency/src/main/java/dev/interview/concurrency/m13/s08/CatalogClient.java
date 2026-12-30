package dev.interview.concurrency.m13.s08;

// A blocking client, like a RestClient or JDBC call: the calling thread waits for the answer (M13 §8).
@FunctionalInterface
public interface CatalogClient {
    Product product(String id);
}
