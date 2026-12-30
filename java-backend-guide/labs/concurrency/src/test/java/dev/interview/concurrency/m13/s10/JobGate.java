package dev.interview.concurrency.m13.s10;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Holds the first run of a job until the test opens it: "started" proves the job is running, "open" lets it end.
public class JobGate {

    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch open = new CountDownLatch(1);

    void holdFirstRun() throws InterruptedException {
        if (started.getCount() == 0) {
            return;
        }
        started.countDown();
        open.await(10, TimeUnit.SECONDS);
    }

    public boolean awaitStarted(Duration bound) throws InterruptedException {
        return started.await(bound.toMillis(), TimeUnit.MILLISECONDS);
    }

    public void open() {
        open.countDown();
    }
}
