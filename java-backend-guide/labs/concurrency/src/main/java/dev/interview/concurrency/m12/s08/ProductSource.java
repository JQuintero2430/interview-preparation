package dev.interview.concurrency.m12.s08;

// The slow, authoritative store behind ProductCache (a database or a remote service in production).
@FunctionalInterface
public interface ProductSource {

    // Returns null when the product does not exist.
    Product load(String id);
}
