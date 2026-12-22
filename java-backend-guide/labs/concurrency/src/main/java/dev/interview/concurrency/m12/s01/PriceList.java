package dev.interview.concurrency.m12.s01;

import java.util.Map;

// An immutable snapshot of prices, replaced as a whole by the caches of the M12 §1 Production scenario.
public record PriceList(long version, Map<String, Long> centsBySku) {

    public PriceList {
        centsBySku = Map.copyOf(centsBySku);
    }
}
