package dev.interview.concurrency.m13.s02;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// A task that swallows interruption (M13 §2): it records each interrupt and goes back to waiting until released, as
// code does that catches InterruptedException and carries on, or that blocks in a call that ignores interrupts. It
// gives up after MAX_BLOCK, so a test that forgets to release it cannot hang the build.
final class StubbornTask implements Callable<String> {

    static final Duration MAX_BLOCK = Duration.ofSeconds(10);

    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch interrupted = new CountDownLatch(1);
    private final CountDownLatch finished = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @Override
    public String call() {
        started.countDown();
        long deadline = System.nanoTime() + MAX_BLOCK.toNanos();
        try {
            while (release.getCount() > 0 && System.nanoTime() < deadline) {
                try {
                    release.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                } catch (InterruptedException e) {
                    interrupted.countDown(); // swallowed: the loop waits again
                }
            }
            return "finished anyway";
        } finally {
            finished.countDown();
        }
    }

    void release() {
        release.countDown();
    }

    void awaitStarted() throws InterruptedException {
        awaitOrFail(started, "start");
    }

    void awaitInterrupted() throws InterruptedException {
        awaitOrFail(interrupted, "be interrupted");
    }

    void awaitFinished() throws InterruptedException {
        awaitOrFail(finished, "finish");
    }

    boolean wasInterrupted() {
        return interrupted.getCount() == 0;
    }

    boolean hasFinished() {
        return finished.getCount() == 0;
    }

    private static void awaitOrFail(CountDownLatch latch, String what) throws InterruptedException {
        if (!latch.await(MAX_BLOCK.toNanos(), TimeUnit.NANOSECONDS)) {
            throw new AssertionError("the task did not " + what + " within " + MAX_BLOCK);
        }
    }
}
