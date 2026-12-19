package dev.interview.concurrency.m11.s12;

import java.util.Map;

// "Don't mutate" (M11 §12): an immutable price list. The record's only field is a Map.copyOf copy, which is
// unmodifiable, so every request thread can read one shared PriceList without a lock. A price change publishes a new
// PriceList instead of editing this one.
public record PriceList(Map<String, Long> centsBySku) implements Pricing {

    public PriceList {
        centsBySku = Map.copyOf(centsBySku);
    }

    @Override
    public long totalOf(Order order) {
        return order.quantities().entrySet().stream()
                .mapToLong(line -> priceOf(line.getKey()) * line.getValue())
                .sum();
    }

    private long priceOf(String sku) {
        Long cents = centsBySku.get(sku);
        if (cents == null) {
            throw new IllegalArgumentException("unknown SKU " + sku);
        }
        return cents;
    }
}
