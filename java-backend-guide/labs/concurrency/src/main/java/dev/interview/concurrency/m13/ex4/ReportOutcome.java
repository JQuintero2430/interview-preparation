package dev.interview.concurrency.m13.ex4;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

// What the desk answers for one request: the report is on its way, or the executor is full and the client should
// come back later (a 503 with Retry-After, in HTTP terms).
public sealed interface ReportOutcome {

    String reportId();

    record Accepted(String reportId, CompletableFuture<Report> report) implements ReportOutcome {
        public Accepted {
            Objects.requireNonNull(reportId, "reportId");
            Objects.requireNonNull(report, "report");
        }
    }

    record TryLater(String reportId, Duration retryAfter) implements ReportOutcome {
        public TryLater {
            Objects.requireNonNull(reportId, "reportId");
            Objects.requireNonNull(retryAfter, "retryAfter");
        }
    }
}
