package dev.interview.concurrency.m13.s01;

// One supplier's price for a request, in cents (M13 §1).
public record Quote(String source, long cents) {}
