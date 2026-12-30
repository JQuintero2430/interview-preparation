package dev.interview.concurrency.m13.s10;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Records the name of the thread that ran each call, so tests can ask "which thread ran it?" without sleeping.
public class ThreadLog {

    private final List<String> threads = new CopyOnWriteArrayList<>();
    private final CountDownLatch firstCall = new CountDownLatch(1);

    public void record() {
        threads.add(Thread.currentThread().getName());
        firstCall.countDown();
    }

    public String awaitFirst(Duration bound) throws InterruptedException {
        if (!firstCall.await(bound.toMillis(), TimeUnit.MILLISECONDS)) {
            throw new AssertionError("no call recorded within " + bound);
        }
        return threads.getFirst();
    }

    public List<String> threads() {
        return List.copyOf(threads);
    }
}
