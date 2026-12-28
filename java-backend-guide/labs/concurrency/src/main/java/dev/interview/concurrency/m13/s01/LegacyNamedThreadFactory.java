package dev.interview.concurrency.m13.s01;

import java.lang.Thread.UncaughtExceptionHandler;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

// The same factory as PoolThreads.named, written the way Java 8 to 17 code does it (M13 §1, Legacy).
public final class LegacyNamedThreadFactory implements ThreadFactory {

    private final String pool;
    private final boolean daemon;
    private final UncaughtExceptionHandler handler;
    private final AtomicInteger next = new AtomicInteger(1); // newThread may be called by several threads at once

    public LegacyNamedThreadFactory(String pool, boolean daemon, UncaughtExceptionHandler handler) {
        this.pool = pool;
        this.daemon = daemon;
        this.handler = handler;
    }

    @Override
    public Thread newThread(Runnable task) {
        Thread thread = new Thread(task, pool + "-" + next.getAndIncrement());
        thread.setDaemon(daemon); // a new Thread inherits the creating thread's daemon status and priority
        thread.setUncaughtExceptionHandler(handler);
        return thread;
    }
}
