package dev.interview.concurrency.m12.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M12 §4: the two deadlock-free movers. The workload moves stock in both directions between every pair of
// warehouses at once, which is exactly what deadlocks a "lock from, then to" mover. The invariants: every run ends
// within the bound, and each warehouse ends with its initial stock plus what the successful moves brought it.
class StockTransfersTest {

    private static final int WAREHOUSES = 4;
    private static final int THREADS = 8;
    private static final int MOVES_PER_THREAD = 2_000;
    private static final int INITIAL_STOCK = 1_000_000; // never runs out: at most 16,000 units leave one warehouse

    @FunctionalInterface
    private interface Mover {
        boolean move(Warehouse from, Warehouse to) throws InterruptedException;
    }

    @RepeatedTest(20)
    @DisplayName("M12 §4 · ordering locks by warehouse id never deadlocks and conserves the stock")
    void orderedMovesFinish() throws InterruptedException {
        runWorkload((from, to) -> {
            StockTransfers.move(from, to, 1);
            return true;
        });
    }

    @RepeatedTest(20)
    @DisplayName("M12 §4 · tryLock with back-off finishes and conserves the stock")
    void backOffMovesFinish() throws InterruptedException {
        runWorkload((from, to) -> StockTransfers.tryMove(from, to, 1, Duration.ofSeconds(5)));
    }

    private static void runWorkload(Mover mover) throws InterruptedException {
        Warehouse[] warehouses = new Warehouse[WAREHOUSES];
        for (int i = 0; i < WAREHOUSES; i++) {
            warehouses[i] = new Warehouse(i, INITIAL_STOCK);
        }
        AtomicIntegerArray expectedDelta = new AtomicIntegerArray(WAREHOUSES);
        Threads.runConcurrently(THREADS, () -> moveRandomly(mover, warehouses, expectedDelta));

        for (int i = 0; i < WAREHOUSES; i++) {
            assertThat(warehouses[i].stock()).isEqualTo(INITIAL_STOCK + expectedDelta.get(i));
            assertThat(warehouses[i].lock().isLocked()).isFalse();
        }
        int total = Arrays.stream(warehouses).mapToInt(Warehouse::stock).sum();
        assertThat(total).isEqualTo(WAREHOUSES * INITIAL_STOCK);
    }

    private static void moveRandomly(Mover mover, Warehouse[] warehouses, AtomicIntegerArray expectedDelta) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int n = 0; n < MOVES_PER_THREAD; n++) {
            int from = random.nextInt(WAREHOUSES);
            int to = (from + 1 + random.nextInt(WAREHOUSES - 1)) % WAREHOUSES; // any other warehouse
            try {
                if (mover.move(warehouses[from], warehouses[to])) {
                    expectedDelta.decrementAndGet(from);
                    expectedDelta.incrementAndGet(to);
                }
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Test
    @DisplayName("M12 §4 · tryMove gives up within its budget while another thread holds one lock, and moves nothing")
    void tryMoveGivesUp() throws InterruptedException {
        Warehouse from = new Warehouse(1, 10);
        Warehouse to = new Warehouse(2, 0);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdInAnotherThread(to.lock(), release);
        try {
            long start = System.nanoTime();
            boolean moved = StockTransfers.tryMove(from, to, 5, Duration.ofMillis(100));
            Duration took = Duration.ofNanos(System.nanoTime() - start);

            assertThat(moved).isFalse();
            assertThat(took).isLessThan(Duration.ofSeconds(2));
            assertThat(from.lock().isLocked()).isFalse(); // it never waits while holding a lock
        } finally {
            release.countDown();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, holder);
        assertThat(from.stock()).isEqualTo(10);
        assertThat(to.stock()).isZero();
    }

    @Test
    @DisplayName("M12 §4 · an ordered move waiting for a lock ends with InterruptedException and holds nothing")
    void orderedMoveIsInterruptible() throws InterruptedException {
        Warehouse low = new Warehouse(1, 10);
        Warehouse high = new Warehouse(2, 10);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdInAnotherThread(high.lock(), release);
        AtomicReference<Throwable> ended = new AtomicReference<>();
        Thread mover = Threads.startDaemon("mover", () -> {
            try {
                StockTransfers.move(high, low, 5); // takes low (id 1) first, then waits for high
            } catch (InterruptedException e) {
                ended.set(e);
            }
        });
        try {
            ThreadStates.awaitState(mover, Thread.State.WAITING);
            assertThat(low.lock().isLocked()).isTrue();
            mover.interrupt();
            Threads.joinAll(Duration.ofSeconds(2), mover);
        } finally {
            release.countDown();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, holder);
        assertThat(ended.get()).isInstanceOf(InterruptedException.class);
        assertThat(low.lock().isLocked()).isFalse();
        assertThat(low.stock()).isEqualTo(10);
        assertThat(high.stock()).isEqualTo(10);
    }

    @Test
    @DisplayName("M12 §4 · tryMove backing off ends with InterruptedException when interrupted")
    void tryMoveIsInterruptible() throws InterruptedException {
        Warehouse from = new Warehouse(1, 10);
        Warehouse to = new Warehouse(2, 0);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holdInAnotherThread(to.lock(), release);
        AtomicReference<Throwable> ended = new AtomicReference<>();
        Thread mover = Threads.startDaemon("mover", () -> {
            try {
                StockTransfers.tryMove(from, to, 5, Duration.ofMinutes(1));
            } catch (InterruptedException e) {
                ended.set(e);
            }
        });
        try {
            ThreadStates.awaitState(mover, Thread.State.TIMED_WAITING); // parked in its back-off
            mover.interrupt();
            Threads.joinAll(Duration.ofSeconds(2), mover);
        } finally {
            release.countDown();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, holder);
        assertThat(ended.get()).isInstanceOf(InterruptedException.class);
        assertThat(from.lock().isLocked()).isFalse();
        assertThat(from.stock()).isEqualTo(10);
    }

    @Test
    @DisplayName("M12 §4 · a move to the same warehouse is a no-op")
    void sameWarehouse() throws InterruptedException {
        Warehouse only = new Warehouse(1, 10);

        StockTransfers.move(only, only, 5);
        assertThat(StockTransfers.tryMove(only, only, 5, Duration.ZERO)).isTrue();

        assertThat(only.stock()).isEqualTo(10);
        assertThat(only.lock().isLocked()).isFalse();
    }

    @Test
    @DisplayName("M12 §4 · a move that fails inside the locks leaves both stocks unchanged and both locks free")
    void failureReleasesBothLocks() {
        Warehouse from = new Warehouse(2, 3);
        Warehouse to = new Warehouse(1, 0);

        assertThatThrownBy(() -> StockTransfers.move(from, to, 5)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> StockTransfers.tryMove(from, to, 5, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(from.stock()).isEqualTo(3);
        assertThat(to.stock()).isZero();
        assertThat(from.lock().isLocked()).isFalse();
        assertThat(to.lock().isLocked()).isFalse();
    }

    @Test
    @DisplayName("M12 §4 · two warehouses with the same id have no lock order, so move refuses them")
    void duplicateIdsHaveNoOrder() {
        Warehouse a = new Warehouse(7, 10);
        Warehouse b = new Warehouse(7, 10);

        assertThatThrownBy(() -> StockTransfers.move(a, b, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("share id 7");
        assertThat(a.stock()).isEqualTo(10);
    }

    private static Thread holdInAnotherThread(Lock lock, CountDownLatch release) throws InterruptedException {
        CountDownLatch held = new CountDownLatch(1);
        Thread holder = Threads.startDaemon("holder", () -> {
            lock.lock();
            try {
                held.countDown();
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                lock.unlock();
            }
        });
        held.await();
        return holder;
    }
}
