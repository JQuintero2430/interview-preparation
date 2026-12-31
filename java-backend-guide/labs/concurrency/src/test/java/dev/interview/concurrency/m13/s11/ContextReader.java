package dev.interview.concurrency.m13.s11;

import java.util.concurrent.CompletableFuture;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Async;

public class ContextReader {

    @Async
    public CompletableFuture<Seen> read() {
        return CompletableFuture.completedFuture(
                new Seen(Thread.currentThread().getName(), MDC.get("requestId"), RequestTenant.current()));
    }
}
