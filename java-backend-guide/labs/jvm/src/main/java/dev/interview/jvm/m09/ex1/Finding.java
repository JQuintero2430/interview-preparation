package dev.interview.jvm.m09.ex1;

// A pause worth an alert, with the GC id that finds it in the log and what the line said.
public record Finding(FindingRule rule, int gcId, String detail) {}
