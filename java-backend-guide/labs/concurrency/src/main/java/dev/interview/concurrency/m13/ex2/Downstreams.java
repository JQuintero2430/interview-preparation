package dev.interview.concurrency.m13.ex2;

import java.util.Objects;

// The three downstream clients of a product page, grouped behind one port (Ex13.2), so the service takes one
// dependency for "the services a page is built from" instead of three.
public record Downstreams(PriceClient price, StockClient stock, ReviewClient reviews) {

    public Downstreams {
        Objects.requireNonNull(price);
        Objects.requireNonNull(stock);
        Objects.requireNonNull(reviews);
    }
}
