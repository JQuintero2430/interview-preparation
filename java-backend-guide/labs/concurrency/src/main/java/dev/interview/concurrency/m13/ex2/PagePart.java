package dev.interview.concurrency.m13.ex2;

import java.util.Locale;

// The parts of a product page, one per downstream call (Ex13.2).
public enum PagePart {
    PRICE,
    STOCK,
    REVIEWS;

    // The prefix of this part's stage names, as a PageObserver sees them: "price:call", "stock:fallback".
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }
}
