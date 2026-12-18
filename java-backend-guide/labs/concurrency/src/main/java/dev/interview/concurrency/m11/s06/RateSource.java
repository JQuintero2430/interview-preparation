package dev.interview.concurrency.m11.s06;

// The slow dependency behind the rate caches of M11 §6: a remote call that can take seconds under load.
@FunctionalInterface
public interface RateSource {

    long fetchMicros(String currencyPair);
}
