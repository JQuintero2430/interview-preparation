package dev.interview.concurrency.m12.s08;

import java.util.concurrent.ConcurrentHashMap;

// M12 §8: a read-through cache. computeIfAbsent runs the loader at most once per absent key, while the key's bin is
// locked: concurrent callers for the same id wait for that one load instead of all calling the source. The price is
// that the load holds the bin lock, so it must be short; a loader that can take seconds belongs outside the map
// (a placeholder future per key, Ex12.3).
public final class ProductCache {

    private final ConcurrentHashMap<String, Product> products = new ConcurrentHashMap<>();
    private final ProductSource source;

    public ProductCache(ProductSource source) {
        this.source = source;
    }

    // Returns null for an unknown id; nothing is cached then, because a null result leaves the key absent.
    // An exception from the loader reaches the caller and leaves the key absent too, so the next call retries.
    public Product get(String id) {
        return products.computeIfAbsent(id, source::load);
    }

    public void invalidate(String id) {
        products.remove(id);
    }

    public int cachedCount() {
        return products.size();
    }
}
