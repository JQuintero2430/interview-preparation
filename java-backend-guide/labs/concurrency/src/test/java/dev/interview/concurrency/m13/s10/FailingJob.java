package dev.interview.concurrency.m13.s10;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.scheduling.annotation.Scheduled;

// Throws on its first run only. Spring's scheduler logs the exception and keeps the schedule.
public class FailingJob {

    private final AtomicInteger runs = new AtomicInteger();

    @Scheduled(fixedDelay = 10)
    public void purgeSessions() {
        if (runs.incrementAndGet() == 1) {
            throw new IllegalStateException("session store unavailable");
        }
    }

    public int runs() {
        return runs.get();
    }
}
