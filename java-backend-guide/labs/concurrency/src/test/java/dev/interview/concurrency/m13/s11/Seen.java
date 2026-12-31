package dev.interview.concurrency.m13.s11;

// What an @Async method found on its thread.
public record Seen(String thread, String requestId, String tenant) {}
