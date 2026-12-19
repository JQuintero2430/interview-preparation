package dev.interview.concurrency.m11.s11;

// An incoming request reduced to what M11 §11 needs: the tenant it belongs to and the path it asks for.
public record Request(String tenantId, String path) {}
