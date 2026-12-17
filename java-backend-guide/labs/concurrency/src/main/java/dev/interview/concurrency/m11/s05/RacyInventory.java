package dev.interview.concurrency.m11.s05;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Stock reservation with a check-then-act bug (M11 §5). Each map call is thread-safe, but the check (get) and the
// act (put) are two calls: two buyers can both see one unit left and both reserve it. There is no data race here,
// because every access goes through ConcurrentHashMap; the bug is a race condition in the compound action.
public final class RacyInventory {

    private final Map<String, Integer> unitsBySku;

    public RacyInventory(Map<String, Integer> initialUnits) {
        this.unitsBySku = new ConcurrentHashMap<>(initialUnits);
    }

    public boolean reserve(String sku) {
        int units = unitsBySku.getOrDefault(sku, 0);
        if (units == 0) { // check
            return false;
        }
        unitsBySku.put(sku, units - 1); // act, on a value another buyer may have changed since the check
        return true;
    }

    public int unitsLeft(String sku) {
        return unitsBySku.getOrDefault(sku, 0);
    }
}
