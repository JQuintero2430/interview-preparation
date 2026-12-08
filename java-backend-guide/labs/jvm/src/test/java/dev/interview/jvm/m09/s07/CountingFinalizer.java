package dev.interview.jvm.m09.s07;

import java.util.concurrent.CountDownLatch;

// An object with a finalizer that does not resurrect: counts the call down on a latch the test holds.
final class CountingFinalizer {

    private final CountDownLatch finalized;

    CountingFinalizer(CountDownLatch finalized) {
        this.finalized = finalized;
    }

    @Override
    @SuppressWarnings("removal")
    protected void finalize() {
        finalized.countDown();
    }
}
