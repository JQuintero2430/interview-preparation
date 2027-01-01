package dev.interview.concurrency.m13.ex2;

import java.util.List;
import java.util.Objects;

// A product page as served (Ex13.2): always a price, the stock and reviews or their fallbacks, and the list of
// optional parts that were replaced by a fallback, so the caller, the metrics and the log can tell a full page from
// a degraded one.
public record ProductPage(
        String productId, Price price, Stock stock, List<Review> reviews, List<Degradation> degradations) {

    public ProductPage {
        Objects.requireNonNull(productId);
        Objects.requireNonNull(price);
        Objects.requireNonNull(stock);
        reviews = List.copyOf(reviews);
        degradations = List.copyOf(degradations);
    }

    public boolean degraded() {
        return !degradations.isEmpty();
    }
}
