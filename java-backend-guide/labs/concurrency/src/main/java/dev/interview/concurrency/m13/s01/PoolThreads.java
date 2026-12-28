package dev.interview.concurrency.m13.s01;

import java.lang.Thread.UncaughtExceptionHandler;
import java.util.concurrent.ThreadFactory;

// Thread factories that name every worker after its pool (M13 §1). The name is the only field of a thread dump
// that says which pool a thread belongs to, so every pool gets one.
public final class PoolThreads {

    private PoolThreads() {}

    // Workers <pool>-1, <pool>-2, ...: platform threads with an explicit daemon flag (otherwise it is inherited from
    // whichever thread happens to create the worker) and a handler for exceptions that escape a task.
    public static ThreadFactory named(String pool, boolean daemon, UncaughtExceptionHandler handler) {
        return Thread.ofPlatform()
                .name(pool + "-", 1)
                .daemon(daemon)
                .uncaughtExceptionHandler(handler)
                .factory();
    }
}
