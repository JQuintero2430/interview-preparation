package dev.interview.concurrency.m13.s01;

// A supplier that answers with a quote, slowly or not at all. fetch() may block on the network and may throw.
public interface QuoteSource {

    String name();

    Quote fetch() throws Exception;
}
