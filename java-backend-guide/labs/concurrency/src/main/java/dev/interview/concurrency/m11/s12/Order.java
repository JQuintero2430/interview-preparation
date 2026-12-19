package dev.interview.concurrency.m11.s12;

import java.util.Map;
import java.util.Objects;

// One customer order (M11 §12): an id and the quantity per SKU. A record with a defensive copy, so an Order can be
// handed to any thread without a lock: nothing can change it after construction.
public record Order(String id, Map<String, Integer> quantities) {

    public Order {
        Objects.requireNonNull(id, "id");
        quantities = Map.copyOf(quantities);
    }
}
