package dev.interview.concurrency.m13.s08;

// What the catalog service returns for a product id (M13 §8). The price service needs the sku.
public record Product(String id, String sku, String name) {}
