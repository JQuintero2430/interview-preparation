package dev.interview.concurrency.m13.s06;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;

// A ScheduledThreadPoolExecutor with the two policies a service usually wants (M13 §6). Cancelled tasks leave the
// queue at once instead of waiting there until their delay elapses, so per-request timeouts that are almost always
// cancelled do not pile up. One-shot delayed tasks that have not fired yet are dropped at shutdown, so a pending 30 s
// timeout does not keep the pool alive for 30 s. Periodic tasks already stop at shutdown by default.
public final class Schedulers {

    private Schedulers() {}

    public static ScheduledThreadPoolExecutor create(String name, int threads) {
        return create(threads, Thread.ofPlatform().name(name + "-", 1).factory()); // non-daemon: the owner stops it
    }

    public static ScheduledThreadPoolExecutor create(int threads, ThreadFactory threadFactory) {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(threads, threadFactory);
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return scheduler;
    }
}
