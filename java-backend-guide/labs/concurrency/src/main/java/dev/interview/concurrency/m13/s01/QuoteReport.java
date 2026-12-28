package dev.interview.concurrency.m13.s01;

import java.util.List;
import java.util.Map;

// What QuoteFetcher learned: the quotes that arrived, in source order, and which sources failed or ran out of time.
// Failures are part of the result, so nobody has to read a Future to find out that a source broke (M13 §1).
public record QuoteReport(List<Quote> quotes, Map<String, String> failures, List<String> timedOut) {

    public QuoteReport {
        quotes = List.copyOf(quotes);
        failures = Map.copyOf(failures);
        timedOut = List.copyOf(timedOut);
    }
}
