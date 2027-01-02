package dev.interview.concurrency.m13.ex4;

import java.util.concurrent.CompletableFuture;

// The asynchronous call the desk depends on. In the Spring application it is the @Async method, called through the
// proxy; the desk does not know that.
@FunctionalInterface
public interface ReportRenderer {

    CompletableFuture<Report> render(String reportId);
}
