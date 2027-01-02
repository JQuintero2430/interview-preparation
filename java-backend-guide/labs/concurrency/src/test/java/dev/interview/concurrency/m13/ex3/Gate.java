package dev.interview.concurrency.m13.ex3;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// A stalled call in the Ex13.3 tests: every thread that passes waits until the test opens the gate, at most
// MAX_STALL, so no test can leave a thread behind. It counts the threads that entered and those that were interrupted.
final class Gate {

    static final Duration MAX_STALL = Duration.ofSeconds(30);

    private final CountDownLatch open = new CountDownLatch(1);
    private final AtomicInteger entered = new AtomicInteger();
    private final AtomicInteger interrupted = new AtomicInteger();

    void pass() throws InterruptedException {
        entered.incrementAndGet();
        try {
            if (!open.await(MAX_STALL.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new IllegalStateException("gate never opened within " + MAX_STALL);
            }
        } catch (InterruptedException e) {
            interrupted.incrementAndGet();
            throw e;
        }
    }

    void open() {
        open.countDown();
    }

    int entered() {
        return entered.get();
    }

    int interrupted() {
        return interrupted.get();
    }
}
