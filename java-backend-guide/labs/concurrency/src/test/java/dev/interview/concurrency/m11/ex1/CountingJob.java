package dev.interview.concurrency.m11.ex1;

import java.util.concurrent.atomic.AtomicInteger;

// A Decorator that counts how many times the worker cleaned up the job it wraps (criterion 4).
final class CountingJob implements Job {

    private final Job delegate;
    private final AtomicInteger cleanUps = new AtomicInteger();

    CountingJob(Job delegate) {
        this.delegate = delegate;
    }

    @Override
    public String id() {
        return delegate.id();
    }

    @Override
    public void execute() throws Exception {
        delegate.execute();
    }

    @Override
    public void cleanUp() {
        cleanUps.incrementAndGet();
        delegate.cleanUp();
    }

    int cleanUps() {
        return cleanUps.get();
    }
}
