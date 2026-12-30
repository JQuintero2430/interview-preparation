package dev.interview.concurrency.m13.s10;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Async;

// Each call holds its executor thread until the test opens the gate (bounded, so a failed test cannot hang).
public class BlockingReports {

    @Async
    public void export(CountDownLatch gate) throws InterruptedException {
        gate.await(10, TimeUnit.SECONDS);
    }
}
