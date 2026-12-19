package dev.interview.concurrency.m11.s10;

import java.util.Map;

// The same rules with every field final and set in the constructor (M11 §10). JLS §17.5: a thread that sees a
// reference to this object only after its constructor finished sees version and the map as the constructor set
// them, and the map's contents at least as up to date, even if the reference reached it through a data race. The
// condition is that the constructor never lets this escape, and that nobody changes the map afterwards: Map.copyOf
// makes an unmodifiable copy, so the caller's map can change later without touching this object.
public final class FrozenPricingRules {

    private final long version;
    private final Map<String, Integer> discountPercentByCategory;

    public FrozenPricingRules(long version, Map<String, Integer> discounts) {
        this.version = version;
        this.discountPercentByCategory = Map.copyOf(discounts);
    }

    public long version() {
        return version;
    }

    public int discountPercent(String category) {
        return discountPercentByCategory.getOrDefault(category, 0);
    }

    public int categoryCount() {
        return discountPercentByCategory.size();
    }
}
