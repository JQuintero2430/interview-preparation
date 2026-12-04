package dev.interview.jvm.m08.s07;

// A record, so §7 can show record components and the rule that a record's final fields stay final under reflection.
public record Line(String sku, int quantity) {}
