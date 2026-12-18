package dev.interview.concurrency.m11.s09;

import java.util.Map;

// One complete, immutable set of discount rules (M11 §9): the result of one reload. A reload builds a new PriceRules
// and swaps it in; nobody ever changes one after it is built, so a reader holding one can use it without a lock.
public record PriceRules(long version, Map<String, Integer> discountPercentByCategory) {

    public PriceRules {
        discountPercentByCategory = Map.copyOf(discountPercentByCategory);
    }

    public int discountPercent(String category) {
        return discountPercentByCategory.getOrDefault(category, 0);
    }
}
