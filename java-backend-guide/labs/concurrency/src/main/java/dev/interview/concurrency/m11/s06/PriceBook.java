package dev.interview.concurrency.m11.s06;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

// A synchronized statement on a private lock object (M11 §6). No code outside this class can reach the lock, so no
// caller can hold it by accident, and the critical sections are only the map accesses.
public final class PriceBook {

    private final Object lock = new Object();
    private final Map<String, Long> centsBySku = new HashMap<>();

    public void put(String sku, long cents) {
        synchronized (lock) {
            centsBySku.put(sku, cents);
        }
    }

    public Optional<Long> price(String sku) {
        synchronized (lock) {
            return Optional.ofNullable(centsBySku.get(sku));
        }
    }
}
