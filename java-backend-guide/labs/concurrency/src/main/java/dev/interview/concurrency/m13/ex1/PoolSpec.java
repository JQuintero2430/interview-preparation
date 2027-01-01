package dev.interview.concurrency.m13.ex1;

import java.time.Duration;
import java.util.Objects;

// Everything that decides how a pool behaves under load, in one value (Ex13.1). The queue is always bounded: there is
// no way to ask for an unbounded one, because an unbounded queue makes the maximum and the overflow strategy dead
// configuration (M13 §3, §4). ThreadPoolExecutor and ArrayBlockingQueue check the numbers themselves (core >= 0,
// max >= 1 and >= core, capacity >= 1, keep-alive >= 0) and throw IllegalArgumentException, so this record only
// checks what they cannot: a usable name and a strategy.
public record PoolSpec(
        String name, int core, int max, int queueCapacity, Duration keepAlive, OverflowStrategy overflow) {

    public PoolSpec {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(keepAlive, "keepAlive");
        Objects.requireNonNull(overflow, "overflow");
        if (name.isBlank()) {
            throw new IllegalArgumentException("a pool needs a name: it is the only link from a thread to its pool");
        }
    }
}
