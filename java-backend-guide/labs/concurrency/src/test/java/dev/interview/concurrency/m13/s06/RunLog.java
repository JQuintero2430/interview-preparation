package dev.interview.concurrency.m13.s06;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// Records every run of one periodic task: when the scheduler meant it to start, when it started and when it ended,
// all on the System.nanoTime() clock, plus how many runs were ever in flight at once. Tests compare these instants
// with each other, never with a duration.
//
// The scheduled instant is read from the task's own ScheduledFuture: getDelay() first, then nanoTime(), so the
// computed value start + delay is never earlier than the instant the scheduler really used (the second clock read is
// later than the one inside getDelay). Bind the future before the first run can read it: every run waits for bind().
final class RunLog {

    static final Duration BOUND = Duration.ofSeconds(10);

    record Run(int index, long scheduledNanos, long startNanos, long endNanos) {

        boolean startedLate() {
            return scheduledNanos < startNanos;
        }
    }

    @FunctionalInterface
    interface Body {
        void run(int index, ScheduledFuture<?> self) throws InterruptedException;
    }

    private final Body body;
    private final CountDownLatch bound = new CountDownLatch(1);
    private final CountDownLatch enough;
    private final AtomicInteger started = new AtomicInteger();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger maxInFlight = new AtomicInteger();
    private final List<Run> runs = new CopyOnWriteArrayList<>();
    private volatile ScheduledFuture<?> self;

    RunLog(int wanted, Body body) {
        this.enough = new CountDownLatch(wanted);
        this.body = body;
    }

    Runnable task() {
        return this::runOnce;
    }

    void bind(ScheduledFuture<?> future) {
        self = future;
        bound.countDown();
    }

    // Waits until `wanted` runs have ended, then returns them in order.
    List<Run> awaitRuns() throws InterruptedException {
        if (!enough.await(BOUND.toNanos(), TimeUnit.NANOSECONDS)) {
            throw new AssertionError("only " + runs.size() + " runs ended within " + BOUND);
        }
        List<Run> copy = new ArrayList<>(runs);
        copy.sort((a, b) -> Integer.compare(a.index(), b.index()));
        return copy;
    }

    int maxInFlight() {
        return maxInFlight.get();
    }

    private void runOnce() {
        try {
            if (!bound.await(BOUND.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new IllegalStateException("future never bound");
            }
            long delay = self.getDelay(TimeUnit.NANOSECONDS);
            long start = System.nanoTime();
            int index = started.getAndIncrement();
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                body.run(index, self);
            } finally {
                inFlight.decrementAndGet();
                runs.add(new Run(index, start + delay, start, System.nanoTime()));
                enough.countDown();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // Keeps the calling run busy until its own scheduled instant lies `periods` periods in the past, so the run
    // overruns by a known number of periods. Parks in short steps; fails after BOUND.
    static void overrunUntil(ScheduledFuture<?> self, Duration period, double periods) {
        long target = -(long) (period.toNanos() * periods);
        long deadline = System.nanoTime() + BOUND.toNanos();
        while (self.getDelay(TimeUnit.NANOSECONDS) > target) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("overrun did not reach " + periods + " periods within " + BOUND);
            }
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
        }
    }

    // Keeps the calling run busy for at least `atLeast`, to make it longer than the period.
    static void busyFor(Duration atLeast) {
        long until = System.nanoTime() + atLeast.toNanos();
        while (System.nanoTime() < until) {
            java.util.concurrent.locks.LockSupport.parkNanos(until - System.nanoTime());
        }
    }
}
