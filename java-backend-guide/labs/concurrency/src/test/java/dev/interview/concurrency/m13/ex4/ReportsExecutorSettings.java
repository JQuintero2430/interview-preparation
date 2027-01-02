package dev.interview.concurrency.m13.ex4;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

// reports.executor.* properties: the bounds of the reports pool, how long context close waits for its work, and the
// Retry-After given to a client the pool turned away. The values are examples, not a sizing rule (M13 §5).
@ConfigurationProperties("reports.executor")
public record ReportsExecutorSettings(
        @DefaultValue("4") int coreSize,
        @DefaultValue("8") int maxSize,
        @DefaultValue("100") int queueCapacity,
        @DefaultValue("10s") Duration awaitTermination,
        @DefaultValue("30s") Duration retryAfter) {

    public ReportsExecutorSettings {
        if (coreSize < 1 || maxSize < coreSize) {
            throw new IllegalArgumentException("need 1 <= core-size <= max-size, got " + coreSize + ", " + maxSize);
        }
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("queue-capacity must be bounded and positive, got " + queueCapacity);
        }
        if (!awaitTermination.isPositive() || !retryAfter.isPositive()) {
            throw new IllegalArgumentException("await-termination and retry-after must be positive");
        }
    }
}
