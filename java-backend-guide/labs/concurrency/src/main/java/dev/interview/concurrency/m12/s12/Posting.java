package dev.interview.concurrency.m12.s12;

// M12 §12: one ledger posting, in cents so that no rounding hides a lost update.
public record Posting(String account, long cents) {}
