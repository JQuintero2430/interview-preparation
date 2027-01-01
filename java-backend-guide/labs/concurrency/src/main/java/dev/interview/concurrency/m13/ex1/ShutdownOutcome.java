package dev.interview.concurrency.m13.ex1;

import java.util.List;

// What ManagedPool.shutdownGracefully did (Ex13.1). finishedInTime: every running and queued task ended within the
// grace period, so nothing was interrupted. Otherwise the running tasks were interrupted, neverStarted holds the
// queued tasks that were drained (their Futures already cancelled), and terminated says whether the workers ended
// within a second grace period after the interrupt.
public record ShutdownOutcome(boolean finishedInTime, boolean terminated, List<Runnable> neverStarted) {

    public ShutdownOutcome {
        neverStarted = List.copyOf(neverStarted);
    }

    static ShutdownOutcome inTime() {
        return new ShutdownOutcome(true, true, List.of());
    }
}
