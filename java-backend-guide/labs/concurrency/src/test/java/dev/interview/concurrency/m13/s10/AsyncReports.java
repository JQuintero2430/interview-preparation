package dev.interview.concurrency.m13.s10;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.scheduling.annotation.Async;

// The @Async return types Spring supports (void, Future, CompletableFuture) and one it refuses (String).
public class AsyncReports {

    private final ThreadLog log;
    private final AtomicInteger titleCalls = new AtomicInteger();

    public AsyncReports(ThreadLog log) {
        this.log = log;
    }

    @Async
    public void refresh(String reportId) {
        log.record();
    }

    @Async
    public CompletableFuture<String> render(String reportId) {
        log.record();
        return CompletableFuture.completedFuture(
                reportId + " rendered on " + Thread.currentThread().getName());
    }

    @Async
    public CompletableFuture<String> renderBroken(String reportId) {
        throw new IllegalStateException("template missing for " + reportId);
    }

    @Async
    public void purge(String reportId) {
        throw new IllegalStateException("purge failed for " + reportId);
    }

    @Async
    public String title(String reportId) {
        titleCalls.incrementAndGet();
        return "Title of " + reportId;
    }

    public int titleCalls() {
        return titleCalls.get();
    }
}
