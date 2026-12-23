package dev.interview.concurrency.m12.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.s03.StampedPoint.Coordinates;
import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.StampedLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M12 §3: optimistic reads with validate-and-fall-back, under a writer that keeps moving the point.
class StampedPointTest {

    private static final int MOVES = 20_000;

    @RepeatedTest(20)
    @DisplayName("M12 §3 · an optimistic reader with validate-and-retry always returns a consistent point")
    void optimisticReadsAreConsistent() throws InterruptedException {
        StampedPoint point = new StampedPoint();
        AtomicReference<Coordinates> torn = new AtomicReference<>();
        CountDownLatch writerDone = new CountDownLatch(1);
        Thread writer = Threads.startDaemon("gps-feed", () -> {
            for (int i = 1; i <= MOVES; i++) {
                point.moveTo(i, i); // the point only ever moves along x = y
            }
            writerDone.countDown();
        });
        Thread[] readers = new Thread[3];
        for (int r = 0; r < readers.length; r++) {
            readers[r] = Threads.startDaemon("dispatcher-" + r, () -> {
                while (writerDone.getCount() > 0) {
                    Coordinates seen = point.coordinates();
                    if (seen.x() != seen.y()) {
                        torn.compareAndSet(null, seen);
                    }
                }
            });
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, writer);
        Threads.joinAll(Threads.DEFAULT_BOUND, readers);

        assertThat(torn.get()).isNull(); // the invariant: no reader ever saw a point off the line
        assertThat(point.coordinates()).isEqualTo(new Coordinates(MOVES, MOVES));
    }

    @Test
    @DisplayName("M12 §3 · a read while a writer holds the lock falls back to the read lock and waits for the writer")
    void readDuringWriteFallsBack() throws InterruptedException {
        StampedLock lock = new StampedLock();
        StampedPoint point = new StampedPoint(lock);
        point.moveTo(1, 1);
        AtomicReference<Coordinates> seen = new AtomicReference<>();

        long stamp = lock.writeLock(); // the test plays a writer that is in the middle of a move
        Thread reader = Threads.startDaemon("reader", () -> seen.set(point.coordinates()));
        try {
            ThreadStates.awaitState(reader, Thread.State.WAITING); // optimistic read failed; now in readLock()
            assertThat(point.fallbackReads()).isEqualTo(1);
            assertThat(seen.get()).isNull();
        } finally {
            lock.unlockWrite(stamp);
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, reader);

        assertThat(seen.get()).isEqualTo(new Coordinates(1, 1));
    }

    @Test
    @DisplayName("M12 §3 · with no writer, reads never take the lock")
    void quietReadsStayOptimistic() {
        StampedPoint point = new StampedPoint();
        point.moveTo(3, 4);

        for (int i = 0; i < 1_000; i++) {
            assertThat(point.coordinates()).isEqualTo(new Coordinates(3, 4));
        }
        assertThat(point.fallbackReads()).isZero();
    }
}
