package dev.interview.concurrency.m11.s10;

import java.util.HashMap;
import java.util.Map;

// Discount rules built in two steps, the way much real code builds them (M11 §10): construct, then load. Its fields
// are plain, so it is effectively immutable at best: nobody changes it after load, but nothing in the class makes a
// loaded instance visible to other threads. Publish it safely (a BlockingQueue, an executor, a volatile field, a lock)
// or another thread may see it at its defaults: version 0 and a null map (JLS §17.4.5).
public final class PricingRules {

    private long version;
    private Map<String, Integer> discountPercentByCategory; // null until load: the default every thread may see

    public PricingRules load(long version, Map<String, Integer> discounts) {
        this.version = version;
        this.discountPercentByCategory = new HashMap<>(discounts);
        return this;
    }

    public long version() {
        return version;
    }

    // Throws NullPointerException on an instance seen in its default state, the symptom of unsafe publication.
    public int discountPercent(String category) {
        return discountPercentByCategory.getOrDefault(category, 0);
    }

    public int categoryCount() {
        return discountPercentByCategory.size();
    }
}
