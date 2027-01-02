package dev.interview.concurrency.m13.ex4;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

// Where failures of void @Async methods end up: a list to read, and a queue to wait on with a bound.
public final class ReportFailures {

    private final List<ReportFailure> all = new CopyOnWriteArrayList<>();
    private final LinkedBlockingQueue<ReportFailure> arrivals = new LinkedBlockingQueue<>();

    public void record(ReportFailure failure) {
        all.add(failure);
        arrivals.add(failure);
    }

    // The next failure not yet taken, or null if none arrives within the bound.
    public ReportFailure next(Duration bound) throws InterruptedException {
        return arrivals.poll(bound.toNanos(), TimeUnit.NANOSECONDS);
    }

    public List<ReportFailure> all() {
        return List.copyOf(all);
    }
}
