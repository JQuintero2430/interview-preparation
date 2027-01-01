package dev.interview.concurrency.m13.ex1;

import java.lang.Thread.UncaughtExceptionHandler;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// The one place a service builds its pools (Ex13.1): a Factory that turns a PoolSpec into a ThreadPoolExecutor whose
// every setting takes effect, and hides it behind a ManagedPool. Each choice here is one rule of M13 §1 to §4: a
// bounded queue, so the maximum and the overflow strategy are reachable; named workers, so a thread dump says which
// pool a thread belongs to; an uncaught-exception handler, so an execute()d task that throws reaches the listener
// instead of System.err; and a counting rejection handler, so overload is visible.
public final class BoundedExecutors {

    private BoundedExecutors() {}

    public static ManagedPool create(PoolSpec spec, PoolListener listener) {
        CountingRejection rejections = new CountingRejection(spec.name(), spec.overflow());
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                spec.core(),
                spec.max(),
                spec.keepAlive().toNanos(),
                TimeUnit.NANOSECONDS,
                new ArrayBlockingQueue<>(spec.queueCapacity()),
                workers(spec.name(), listener),
                rejections);
        return new ManagedPool(spec.name(), pool, rejections);
    }

    // Workers <name>-1, <name>-2, ... Non-daemon, as M13 §2 recommends: the JVM does not exit while a worker lives,
    // so the pool's owner must shut it down, and a pool nobody stops is noticed instead of losing work silently.
    private static ThreadFactory workers(String name, PoolListener listener) {
        UncaughtExceptionHandler report = (worker, failure) -> listener.taskFailed(name, worker, failure);
        return Thread.ofPlatform()
                .name(name + "-", 1)
                .daemon(false)
                .uncaughtExceptionHandler(report)
                .factory();
    }
}
