package dev.interview.concurrency.m11.s05;

import java.util.HashMap;
import java.util.Map;

// The fix for RacyInventory (M11 §5): the check and the act run under one lock, so no other reserve can run between
// them. The map itself is a plain HashMap: every access to it holds this object's monitor, so the lock, not the map,
// makes the class thread-safe.
public final class Inventory {

    private final Map<String, Integer> unitsBySku;

    public Inventory(Map<String, Integer> initialUnits) {
        this.unitsBySku = new HashMap<>(initialUnits);
    }

    public synchronized boolean reserve(String sku) {
        int units = unitsBySku.getOrDefault(sku, 0);
        if (units == 0) {
            return false;
        }
        unitsBySku.put(sku, units - 1);
        return true;
    }

    public synchronized int unitsLeft(String sku) {
        return unitsBySku.getOrDefault(sku, 0);
    }
}
