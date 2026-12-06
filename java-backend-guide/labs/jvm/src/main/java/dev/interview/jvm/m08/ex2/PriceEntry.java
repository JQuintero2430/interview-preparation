package dev.interview.jvm.m08.ex2;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

// The starting point of Ex08.2, as a pricing service first wrote it: every value is an object. A cache keeps
// millions of these, so each boxed number, the timestamp's three objects and the list's array and Integers are
// paid for once per entry.
public record PriceEntry(Long id, Double price, String currency, LocalDateTime timestamp, List<Integer> tiers) {

    public PriceEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(timestamp, "timestamp");
        tiers = List.copyOf(tiers);
    }
}
