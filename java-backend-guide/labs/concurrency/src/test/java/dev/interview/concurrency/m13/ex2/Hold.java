package dev.interview.concurrency.m13.ex2;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// A downstream call that does not answer (Ex13.2 tests): the work signals that it started, then waits for the test to
// release it, at most MAX_HOLD so no test can leave a thread behind. It records how the wait ended.
final class Hold {

    static final Duration MAX_HOLD = Duration.ofSeconds(30);

    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch finished = new CountDownLatch(1);
    private volatile boolean interrupted;

    // The work behind the call: returns lateValue if released, throws if interrupted.
    <T> T await(T lateValue) throws InterruptedException {
        started.countDown();
        try {
            release.await(MAX_HOLD.toNanos(), TimeUnit.NANOSECONDS);
            return lateValue;
        } catch (InterruptedException e) {
            interrupted = true;
            throw e;
        } finally {
            finished.countDown();
        }
    }

    void release() {
        release.countDown();
    }

    boolean awaitStarted(Duration bound) throws InterruptedException {
        return started.await(bound.toNanos(), TimeUnit.NANOSECONDS);
    }

    boolean awaitFinished(Duration bound) throws InterruptedException {
        return finished.await(bound.toNanos(), TimeUnit.NANOSECONDS);
    }

    boolean finished() {
        return finished.getCount() == 0;
    }

    boolean interrupted() {
        return interrupted;
    }
}
