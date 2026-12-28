package dev.interview.concurrency.m13.s02;

import java.util.List;

// What PoolShutdown.shutdownGracefully observed (M13 §2): whether the pool terminated, whether it needed
// shutdownNow, and the tasks that never started (each one already cancelled, so nobody waits on it forever).
public record ShutdownReport(boolean terminated, boolean forced, List<Runnable> neverStarted) {

    public ShutdownReport {
        neverStarted = List.copyOf(neverStarted);
    }
}
