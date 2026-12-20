package dev.interview.concurrency.m11.ex1;

// How one job ended, as the ReportWorker records it. A cancellation is not a failure.
public enum JobOutcome {
    COMPLETED,
    FAILED,
    CANCELLED
}
