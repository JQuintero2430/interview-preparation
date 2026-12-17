package dev.interview.concurrency.m11.s02;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

// A Thread runs a Runnable, which returns nothing and throws no checked exception. FutureTask adapts a Callable:
// it is a Runnable for the thread and a Future for the caller, which receives the value or the exception (M11 §2).
public final class CallableOnThread {

    private CallableOnThread() {}

    public static <V> FutureTask<V> startOnNewThread(String threadName, Callable<V> callable) {
        FutureTask<V> task = new FutureTask<>(callable);
        Thread.ofPlatform().name(threadName).start(task); // the thread calls task.run(), which calls call()
        return task; // the caller blocks in get() until call() returns or throws
    }
}
