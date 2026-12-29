package dev.interview.concurrency.m13.s03;

import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;

// A pool built by hand so that every number in its configuration takes effect (M13 §3): the queue is bounded, so the
// pool grows past its core size once the queue is full and the maximum is reachable; the threads are named after the
// pool; the rejection policy is explicit; failures are reported with the task. Which policy to choose is §4's topic.
public final class BoundedPools {

    private BoundedPools() {}

    public static ThreadPoolExecutor create(
            String name, int core, int max, int queueCapacity, Duration keepAlive, TaskFailureListener listener) {
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("a bounded pool needs a queue capacity of at least 1: " + queueCapacity);
        }
        return new FailureReportingExecutor(
                core,
                max,
                keepAlive,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name(name + "-", 1).factory(), // non-daemon: the pool's owner must stop it (§2)
                listener);
    }
}
