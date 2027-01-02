package dev.interview.concurrency.m13.ex4;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;

// The caller of the asynchronous renderer (Ex13.4): it decides what a full executor means for the client. Spring's
// TaskRejectedException is a RejectedExecutionException, so plain Java code can catch it without knowing Spring.
public final class ReportDesk {

    private final ReportRenderer renderer;
    private final Duration retryAfter;

    public ReportDesk(ReportRenderer renderer, Duration retryAfter) {
        this.renderer = Objects.requireNonNull(renderer, "renderer");
        this.retryAfter = Objects.requireNonNull(retryAfter, "retryAfter");
    }

    public ReportOutcome request(String reportId) {
        try {
            return new ReportOutcome.Accepted(reportId, renderer.render(reportId));
        } catch (RejectedExecutionException full) {
            return new ReportOutcome.TryLater(reportId, retryAfter);
        }
    }
}
