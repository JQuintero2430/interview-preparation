package dev.interview.concurrency.m12.s11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class CountDownLatchTest {

    @Test
    @DisplayName("M12 §11 · await returns once the count reaches zero and a late await returns at once")
    void awaitReturnsAtZero() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(2);
        AtomicBoolean passed = new AtomicBoolean();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            try {
                latch.await();
                passed.set(true);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING);
        // What a thread dump's "parking to wait for" line names: the latch's AQS subclass.
        assertThat(LockSupport.getBlocker(waiter).getClass().getName())
                .isEqualTo("java.util.concurrent.CountDownLatch$Sync");
        latch.countDown();
        assertThat(latch.getCount()).isEqualTo(1);
        assertThat(waiter.getState()).isEqualTo(Thread.State.WAITING);
        latch.countDown();
        Threads.joinAll(Duration.ofSeconds(5), waiter);
        assertThat(passed).isTrue();

        long start = System.nanoTime();
        latch.await(); // late await: the count is already zero
        assertThat(latch.await(0, TimeUnit.SECONDS)).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
    }

    @Test
    @DisplayName("M12 §11 · a CountDownLatch cannot be reused: countDown at zero has no effect")
    void cannotBeReused() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        latch.countDown();
        latch.countDown();
        latch.countDown();
        assertThat(latch.getCount()).isZero();
        assertThat(latch.await(0, TimeUnit.SECONDS)).isTrue();
        assertThat(latch.toString()).endsWith("[Count = 0]");
    }

    @Test
    @DisplayName("M12 §11 · a negative count is rejected and a count of zero is open from the start")
    void constructorCounts() throws InterruptedException {
        assertThatThrownBy(() -> new CountDownLatch(-1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("count < 0");
        assertThat(new CountDownLatch(0).await(0, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("M12 §11 · a timed await returns false within its bound while the count is above zero")
    void timedAwaitTimesOut() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        long start = System.nanoTime();
        assertThat(latch.await(100, TimeUnit.MILLISECONDS)).isFalse();
        Duration waited = Duration.ofNanos(System.nanoTime() - start);
        assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(100)).isLessThan(Duration.ofSeconds(2));
        assertThat(latch.getCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("M12 §11 · an interrupted await throws InterruptedException and leaves the count unchanged")
    void interruptedAwait() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            try {
                latch.await();
            } catch (InterruptedException e) {
                interrupted.set(true);
            }
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING);
        waiter.interrupt();
        Threads.joinAll(Duration.ofSeconds(5), waiter);
        assertThat(interrupted).isTrue();
        assertThat(latch.getCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("M12 §11 · a worker that throws before countDown leaves the waiter waiting until its timeout")
    void exceptionSkipsCountDown() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(2);
        Runnable fragile = () -> {
            if (Thread.currentThread().getName().equals("worker-1")) {
                throw new IllegalStateException("cache load failed");
            }
            done.countDown(); // not in finally: worker-1 never gets here
        };
        Thread w0 = Threads.startDaemon("worker-0", fragile);
        Thread w1 = Thread.ofPlatform().name("worker-1").daemon().unstarted(fragile);
        w1.setUncaughtExceptionHandler((t, e) -> {}); // keep the test log quiet
        w1.start();
        Threads.joinAll(Duration.ofSeconds(5), w0, w1);
        assertThat(done.await(200, TimeUnit.MILLISECONDS)).isFalse();
        assertThat(done.getCount()).isEqualTo(1);
    }

    private static final class Box {
        int value; // plain field: visibility comes only from the latch
    }

    @RepeatedTest(20)
    @DisplayName("M12 §11 · a plain write before countDown is seen after await returns")
    void happensBefore() throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(1);
        Box box = new Box();
        Threads.startDaemon("writer", () -> {
            box.value = 42;
            ready.countDown();
        });
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(box.value).isEqualTo(42);
    }
}
