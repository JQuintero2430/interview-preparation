package dev.interview.concurrency.m13.ex4;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

// Test-side ReportSource: loads may be held on a gate (bounded, interruptible), refreshes always fail, and every
// start, finish and interrupt is recorded.
final class GatedSource implements ReportSource {

    private static final Duration MAX_HOLD = Duration.ofSeconds(10);

    private final boolean held;
    private final CountDownLatch gate = new CountDownLatch(1);
    private final Semaphore started = new Semaphore(0);
    private final List<String> loaded = new CopyOnWriteArrayList<>();
    private final Set<String> interrupted = ConcurrentHashMap.newKeySet();

    private GatedSource(boolean held) {
        this.held = held;
    }

    static GatedSource open() {
        return new GatedSource(false);
    }

    static GatedSource held() {
        return new GatedSource(true);
    }

    @Override
    public String load(String reportId) {
        started.release();
        if (held) {
            waitForGate(reportId);
        }
        loaded.add(reportId);
        return "body of " + reportId;
    }

    @Override
    public void refresh(String reportId) {
        throw new IllegalStateException("source down while refreshing " + reportId);
    }

    void release() {
        gate.countDown();
    }

    boolean awaitStarted(int loads, Duration bound) throws InterruptedException {
        return started.tryAcquire(loads, bound.toNanos(), TimeUnit.NANOSECONDS);
    }

    List<String> loaded() {
        return List.copyOf(loaded);
    }

    Set<String> interrupted() {
        return Set.copyOf(interrupted);
    }

    private void waitForGate(String reportId) {
        try {
            if (!gate.await(MAX_HOLD.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new IllegalStateException("gate never opened for " + reportId);
            }
        } catch (InterruptedException e) {
            interrupted.add(reportId);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while loading " + reportId, e);
        }
    }
}
