package dev.interview.concurrency.m13.s08;

// The response the endpoint builds from the three downstream answers (M13 §8).
public record ProductPage(Product product, Price price, Rating rating) {}
