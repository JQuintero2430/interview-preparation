package dev.interview.concurrency.m11.s02;

import java.util.concurrent.atomic.AtomicReference;

// start() creates a new thread that calls run(); calling run() yourself is an ordinary method call (M11 §2).
public final class StartVsRun {

    private StartVsRun() {}

    // Returns the name of the thread that executed the task when run() is called directly.
    public static String nameSeenByRun() {
        AtomicReference<String> seen = new AtomicReference<>();
        Thread worker = new Thread(() -> seen.set(Thread.currentThread().getName()), "worker");
        worker.run(); // no new thread: the task runs on the caller, and worker stays NEW
        return seen.get();
    }

    // Returns the name of the thread that executed the task when start() is called.
    public static String nameSeenByStart() throws InterruptedException {
        AtomicReference<String> seen = new AtomicReference<>();
        Thread worker = new Thread(() -> seen.set(Thread.currentThread().getName()), "worker");
        worker.start(); // a new thread named "worker" calls run()
        worker.join(); // waits for it, and makes its write visible here (§3, §8)
        return seen.get();
    }
}
