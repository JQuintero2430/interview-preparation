package dev.interview.concurrency.m13.s08;

// What the pricing service returns for a sku (M13 §8).
public record Price(String sku, long cents) {}
