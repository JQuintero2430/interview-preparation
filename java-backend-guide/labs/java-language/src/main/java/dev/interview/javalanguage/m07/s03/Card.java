package dev.interview.javalanguage.m07.s03;

// Records are implicitly final, so they need no modifier to be permitted subtypes.
public record Card(String last4, long amountCents) implements Payment {}
