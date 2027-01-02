package dev.interview.concurrency.m13.ex3;

import java.util.concurrent.atomic.AtomicInteger;

// Measures, from outside the pipeline, how many chunks are in memory (Ex13.3 tests): the fake file counts a chunk in
// when it is read, the fake storage counts it out when its upload succeeds. It keeps the highest value seen.
final class Gauge {

    private final AtomicInteger current = new AtomicInteger();
    private final AtomicInteger max = new AtomicInteger();

    void in() {
        int now = current.incrementAndGet();
        max.accumulateAndGet(now, Math::max);
    }

    void out() {
        current.decrementAndGet();
    }

    int max() {
        return max.get();
    }
}
