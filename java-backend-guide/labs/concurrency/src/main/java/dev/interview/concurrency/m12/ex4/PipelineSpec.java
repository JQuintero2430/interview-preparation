package dev.interview.concurrency.m12.ex4;

import java.util.Objects;

// Exercise 12.4: the shape of a pipeline. capacity is how many accepted items may wait for a consumer (the bound that
// makes producers wait); consumers is how many threads take and handle them; name prefixes the thread names, which is
// what a thread dump shows.
public record PipelineSpec(String name, int capacity, int consumers) {

    public PipelineSpec {
        Objects.requireNonNull(name, "name");
        if (capacity < 1 || consumers < 1) {
            throw new IllegalArgumentException("capacity and consumers must be at least 1");
        }
    }
}
