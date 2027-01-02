package dev.interview.concurrency.m13.ex4;

import java.util.Objects;

// A rendered report, stamped with the thread that rendered it and the request context that thread saw. A missing
// context shows as null: that is what the tests look for.
public record Report(String reportId, String body, String renderedOn, String requestId, String userId) {

    public Report {
        Objects.requireNonNull(reportId, "reportId");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(renderedOn, "renderedOn");
    }
}
