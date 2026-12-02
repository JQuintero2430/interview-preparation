package dev.interview.javalanguage.m07.ex3.model;

import java.util.Objects;

// An order the plugins check. Lives in module app.model, which app.api passes on with requires transitive.
public record Order(String id, long amountCents) {

    public Order {
        Objects.requireNonNull(id, "id");
    }
}
