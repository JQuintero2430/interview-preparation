package dev.interview.concurrency.m13.ex2;

// Units available, or "unknown" when the inventory service could not say in time (Ex13.2's fallback).
public record Stock(int available, boolean known) {

    public static Stock of(int available) {
        return new Stock(available, true);
    }

    public static Stock unknown() {
        return new Stock(0, false);
    }
}
