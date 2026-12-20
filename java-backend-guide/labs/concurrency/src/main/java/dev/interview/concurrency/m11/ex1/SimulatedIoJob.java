package dev.interview.concurrency.m11.ex1;

import java.time.Duration;

// A job that waits on a slow dependency, simulated by sleep. It propagates InterruptedException: sleep wakes at once
// when the worker is cancelled, with the status cleared, and the worker restores it.
public record SimulatedIoJob(String id, Duration latency) implements Job {

    @Override
    public void execute() throws InterruptedException {
        Thread.sleep(latency);
    }
}
