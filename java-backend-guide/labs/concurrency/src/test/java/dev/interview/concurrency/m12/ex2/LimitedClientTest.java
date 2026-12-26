package dev.interview.concurrency.m12.ex2;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

// Exercise 12.2: one test (or more) per acceptance criterion, each named "Ex12.2 · (k) …". Callers start together at
// a barrier, a call is held inside the downstream with a latch, waits are checked with bounded polls, and every thread
// a test starts is a daemon joined with a bound (M12 plan §1).
class LimitedClientTest {

    private static final Duration BOUND = Duration.ofSeconds(2);
    private static final Duration LONG_WAIT = Duration.ofSeconds(10);

    // (1) ------------------------------------------------------------------------------------------------------------

    @RepeatedTest(20)
    @DisplayName("Ex12.2 · (1) 32 callers × 50 calls through a limit of 4 never have more than 4 calls in flight")
    void neverMoreThanTheLimitInFlight() throws InterruptedException {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger highWater = new AtomicInteger();
        LimitedClient<String> client = new LimitedClient<>(
                request -> {
                    highWater.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
                    try {
                        for (int i = 0; i < 20; i++) {
                            Thread.yield(); // stay inside a little, so callers overlap
                        }
                        return "ok " + request;
                    } finally {
                        inFlight.decrementAndGet();
                    }
                },
                4,
                Fairness.FIFO);

        Callers.run(32, LONG_WAIT, caller -> {
            for (int i = 0; i < 50; i++) {
                assertThat(client.call(caller + "-" + i, LONG_WAIT)).isEqualTo("ok " + caller + "-" + i);
            }
        });

        assertThat(highWater.get()).isBetween(1, 4);
        assertThat(client.availablePermits()).isEqualTo(4);
        assertThat(client.metrics().snapshot()).isEqualTo(new CallMetrics.Snapshot(32 * 50, 0, 0));
    }

    @Test
    @DisplayName("Ex12.2 · (1) the limit is reachable: 4 calls can be inside the downstream at the same time")
    void fourCallsRunTogether() throws InterruptedException {
        Held held = new Held(4);
        LimitedClient<String> client = new LimitedClient<>(held::send, 4, Fairness.FIFO);
        Thread[] holders = new Thread[4];
        for (int i = 0; i < 4; i++) {
            holders[i] = startCalling(client, "held-" + i, new AtomicReference<>());
        }
        try {
            assertThat(held.entered.await(BOUND.toMillis(), TimeUnit.MILLISECONDS))
                    .isTrue();
            assertThat(client.availablePermits()).isZero();
        } finally {
            held.gate.countDown();
        }
        joinWithin(BOUND, holders);
        assertThat(client.availablePermits()).isEqualTo(4);
    }

    // (2) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex12.2 · (2) with every permit busy, call waits its timeout and fails with RejectedCallException"
            + " carrying the wait; the downstream is not called")
    void rejectsAfterItsTimeout() throws Exception {
        Held held = new Held(1);
        AtomicInteger sent = new AtomicInteger();
        LimitedClient<String> client = new LimitedClient<>(
                request -> {
                    sent.incrementAndGet();
                    return held.send(request);
                },
                1,
                Fairness.FIFO);
        Thread holder = startCalling(client, "holder", new AtomicReference<>());
        try {
            assertThat(held.entered.await(BOUND.toMillis(), TimeUnit.MILLISECONDS))
                    .isTrue();

            long start = System.nanoTime();
            RejectedCallException rejected = catchRejected(() -> client.call("late", Duration.ofMillis(100)));
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

            assertThat(rejected.timeout()).isEqualTo(Duration.ofMillis(100));
            assertThat(rejected.waited()).isBetween(Duration.ofMillis(100), elapsed);
            assertThat(elapsed).isLessThan(BOUND);
            assertThat(rejected.getMessage()).startsWith("no permit within PT0.1S (waited ");
            assertThat(sent.get()).isEqualTo(1); // only the holder's call reached the downstream
            assertThat(client.availablePermits()).isZero(); // the rejected caller released nothing

            RejectedCallException atOnce = catchRejected(() -> client.call("now", Duration.ZERO));
            assertThat(atOnce.waited()).isLessThan(BOUND);
        } finally {
            held.gate.countDown();
        }
        joinWithin(BOUND, holder);
        assertThat(client.availablePermits()).isEqualTo(1);
        assertThat(client.metrics().snapshot()).isEqualTo(new CallMetrics.Snapshot(1, 0, 2));
    }

    // (3) ------------------------------------------------------------------------------------------------------------

    @RepeatedTest(10)
    @DisplayName("Ex12.2 · (3) 1,000 calls with downstream exceptions, a downstream interrupt and interrupted waits"
            + " leave all 4 permits available")
    void mixedFailuresLeakNoPermit() throws InterruptedException {
        LimitedClient<String> client = new LimitedClient<>(LimitedClientTest::flakyDownstream, 4, Fairness.FIFO);

        Callers.run(8, LONG_WAIT, caller -> {
            for (int i = 0; i < 125; i++) {
                callAndCheckOutcome(client, caller * 125 + i);
            }
        });

        assertThat(client.availablePermits()).isEqualTo(4);
        CallMetrics.Snapshot metrics = client.metrics().snapshot();
        assertThat(metrics.attempts()).isEqualTo(1_000);
        assertThat(metrics).isEqualTo(new CallMetrics.Snapshot(200, 600, 200));
    }

    @Test
    @DisplayName("Ex12.2 · (3) a caller interrupted while it waits for a permit ends with InterruptedException and"
            + " takes nothing")
    void interruptWhileWaitingTakesNothing() throws InterruptedException {
        Held held = new Held(1);
        LimitedClient<String> client = new LimitedClient<>(held::send, 1, Fairness.FIFO);
        Thread holder = startCalling(client, "holder", new AtomicReference<>());
        AtomicReference<Throwable> waiterEnded = new AtomicReference<>();
        Thread waiter;
        try {
            assertThat(held.entered.await(BOUND.toMillis(), TimeUnit.MILLISECONDS))
                    .isTrue();
            waiter = startCalling(client, "waiter", waiterEnded);
            ThreadStates.awaitState(waiter, Thread.State.TIMED_WAITING); // parked in tryAcquire, queued
            waiter.interrupt();
            joinWithin(BOUND, waiter);
            assertThat(waiterEnded.get()).isInstanceOf(InterruptedException.class);
            assertThat(client.availablePermits()).isZero(); // still the holder's
        } finally {
            held.gate.countDown();
        }
        joinWithin(BOUND, holder);
        assertThat(client.availablePermits()).isEqualTo(1);
    }

    @Test
    @DisplayName("Ex12.2 · (3) a call interrupted inside the downstream ends with InterruptedException and returns"
            + " its permit")
    void interruptInsideTheDownstreamReturnsThePermit() throws InterruptedException {
        Held held = new Held(1);
        LimitedClient<String> client = new LimitedClient<>(held::send, 1, Fairness.FIFO);
        AtomicReference<Throwable> holderEnded = new AtomicReference<>();
        Thread holder = startCalling(client, "holder", holderEnded);
        try {
            assertThat(held.entered.await(BOUND.toMillis(), TimeUnit.MILLISECONDS))
                    .isTrue();
            holder.interrupt(); // the downstream waits on the gate, interruptibly
            joinWithin(BOUND, holder);
        } finally {
            held.gate.countDown();
        }
        assertThat(holderEnded.get()).isInstanceOf(InterruptedException.class);
        assertThat(client.availablePermits()).isEqualTo(1);
        assertThat(client.metrics().snapshot()).isEqualTo(new CallMetrics.Snapshot(0, 1, 0));
    }

    @Test
    @DisplayName("Ex12.2 · (3) an Error from the downstream is not caught or counted, and its permit still comes back")
    void anErrorStillReturnsThePermit() {
        LimitedClient<String> client = new LimitedClient<>(
                request -> {
                    throw new StackOverflowError("deep recursion in the parser");
                },
                1,
                Fairness.FIFO);
        assertThatThrownBy(() -> client.call("x", BOUND))
                .isExactlyInstanceOf(StackOverflowError.class)
                .hasMessage("deep recursion in the parser");
        assertThat(client.availablePermits()).isEqualTo(1);
        assertThat(client.metrics().snapshot()).isEqualTo(new CallMetrics.Snapshot(0, 0, 0));
    }

    // (4) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex12.2 · (4) a permit closed by the caller and again by try-with-resources is returned once;"
            + " a bare Semaphore released twice goes above its limit")
    void doubleCloseReturnsOnePermit() throws RejectedCallException, InterruptedException {
        LimitedClient<String> client = new LimitedClient<>(request -> "ok", 2, Fairness.FIFO);
        try (Permit permit = client.acquire(BOUND)) {
            try {
                assertThat(client.availablePermits()).isEqualTo(1);
            } finally {
                permit.close(); // the caller's own finally
            }
            assertThat(permit.isReleased()).isTrue();
            assertThat(client.availablePermits()).isEqualTo(2);
        } // try-with-resources closes it again: nothing more is returned
        assertThat(client.availablePermits()).isEqualTo(2);

        Semaphore bare = new Semaphore(2);
        bare.acquire();
        bare.release();
        bare.release(); // the same double release without the guard
        assertThat(bare.availablePermits()).isEqualTo(3);
    }

    @RepeatedTest(20)
    @DisplayName("Ex12.2 · (4) 8 callers × 100 permits, each closed twice at the same moment by two threads,"
            + " never raise availablePermits above 4")
    void concurrentClosesNeverOverRelease() throws InterruptedException {
        LimitedClient<String> client = new LimitedClient<>(request -> "ok", 4, Fairness.FIFO);
        AtomicBoolean done = new AtomicBoolean();
        AtomicInteger highestSeen = new AtomicInteger();
        Thread gauge = Threads.startDaemon("gauge", () -> {
            while (!done.get()) {
                highestSeen.accumulateAndGet(client.availablePermits(), Math::max);
            }
        });
        try {
            Callers.run(8, LONG_WAIT, caller -> {
                for (int i = 0; i < 100; i++) {
                    closeTwiceAtOnce(client.acquire(LONG_WAIT));
                }
            });
        } finally {
            done.set(true);
        }
        joinWithin(BOUND, gauge);
        assertThat(highestSeen.get()).isLessThanOrEqualTo(4);
        assertThat(client.availablePermits()).isEqualTo(4);
    }

    // (5) ------------------------------------------------------------------------------------------------------------

    @RepeatedTest(20)
    @DisplayName("Ex12.2 · (5) after the callers join, succeeded + failed + rejected equals the attempts, and each"
            + " counter equals what the callers saw")
    void metricsAddUpToTheAttempts() throws InterruptedException {
        LimitedClient<String> client = new LimitedClient<>(
                request -> {
                    Thread.yield();
                    if (request.hashCode() % 3 == 0) {
                        throw new IOException("partner returned 503");
                    }
                    return "ok";
                },
                2,
                Fairness.BARGING);
        AtomicLong succeeded = new AtomicLong();
        AtomicLong failed = new AtomicLong();
        AtomicLong rejected = new AtomicLong();

        Callers.run(16, LONG_WAIT, caller -> {
            for (int i = 0; i < 100; i++) {
                try {
                    client.call(caller + "-" + i, Duration.ofNanos(50_000)); // short: some callers are rejected
                    succeeded.incrementAndGet();
                } catch (DownstreamException e) {
                    failed.incrementAndGet();
                } catch (RejectedCallException e) {
                    rejected.incrementAndGet();
                }
            }
        });

        CallMetrics.Snapshot metrics = client.metrics().snapshot();
        assertThat(metrics.attempts()).isEqualTo(16 * 100);
        assertThat(metrics).isEqualTo(new CallMetrics.Snapshot(succeeded.get(), failed.get(), rejected.get()));
        assertThat(client.availablePermits()).isEqualTo(2);
    }

    // (6) ------------------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(Fairness.class)
    @DisplayName("Ex12.2 · (6) fairness is a constructor option: FIFO builds a fair semaphore, BARGING a non-fair one")
    void fairnessIsAConstructorOption(Fairness fairness) {
        LimitedClient<String> client = new LimitedClient<>(request -> "ok", 3, fairness);
        assertThat(client.isFair()).isEqualTo(fairness == Fairness.FIFO);
        assertThat(client.maxInFlight()).isEqualTo(3);
        assertThatThrownBy(() -> new LimitedClient<String>(request -> "ok", 0, fairness))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxInFlight must be positive: 0");
    }

    @RepeatedTest(20)
    @DisplayName("Ex12.2 · (6) FIFO: a permit released while a caller is queued goes to that caller, never to a"
            + " newcomer that asks at the same moment")
    void fifoServesTheQueuedCallerFirst() throws Exception {
        assertThat(newcomerAfterRelease(Fairness.FIFO)).isFalse();
    }

    @RepeatedTest(20)
    @DisplayName("Ex12.2 · (6) BARGING: the newcomer may take the released permit ahead of the queued caller;"
            + " either way the queued caller is served and no permit is lost")
    void bargingMayServeTheNewcomer() throws Exception {
        boolean newcomerServed = newcomerAfterRelease(Fairness.BARGING);
        assertThat(newcomerServed).isIn(true, false); // permitted set: both orders are allowed
    }

    // helpers --------------------------------------------------------------------------------------------------------

    // Holds the only permit, queues a caller, then releases and at once asks for a permit without waiting. The queued
    // caller stays inside the downstream once it gets the permit, so a newcomer can only win by barging, never because
    // the queued call had already finished. Returns whether the newcomer got the permit; in both cases the queued
    // caller is served afterwards and the permit comes back.
    private static boolean newcomerAfterRelease(Fairness fairness) throws Exception {
        Held inside = new Held(1);
        LimitedClient<String> client = new LimitedClient<>(inside::send, 1, fairness);
        AtomicReference<Throwable> waiterEnded = new AtomicReference<>();
        Thread waiter;
        boolean newcomerServed;
        try {
            try (Permit held = client.acquire(BOUND)) {
                waiter = startCalling(client, "queued", waiterEnded);
                ThreadStates.awaitState(waiter, Thread.State.TIMED_WAITING); // queued in tryAcquire
                held.close();
                newcomerServed = tryNewcomer(client);
            }
            assertThat(inside.entered.await(BOUND.toMillis(), TimeUnit.MILLISECONDS))
                    .isTrue();
        } finally {
            inside.gate.countDown();
        }
        joinWithin(BOUND, waiter);
        assertThat(waiterEnded.get()).isNull(); // the queued caller's call returned normally
        assertThat(client.availablePermits()).isEqualTo(1);
        return newcomerServed;
    }

    private static boolean tryNewcomer(LimitedClient<String> client) throws InterruptedException {
        try (var _ = client.acquire(Duration.ZERO)) {
            return true;
        } catch (RejectedCallException e) {
            return false;
        }
    }

    private static void closeTwiceAtOnce(Permit permit) throws Exception {
        CyclicBarrier together = new CyclicBarrier(2);
        Thread other = Thread.ofPlatform().daemon().start(() -> closeAfter(together, permit));
        together.await(BOUND.toMillis(), TimeUnit.MILLISECONDS);
        permit.close();
        joinWithin(BOUND, other);
        assertThat(permit.isReleased()).isTrue();
    }

    private static void closeAfter(CyclicBarrier together, Permit permit) {
        try {
            together.await(BOUND.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            permit.close();
        }
    }

    // Request n decides its own outcome: n % 5 = 0 succeeds, 1 throws IOException, 2 IllegalStateException, 3 an
    // InterruptedException from inside the downstream, 4 is a caller already interrupted when it asks for a permit.
    private static String flakyDownstream(String request) throws Exception {
        switch (Integer.parseInt(request) % 5) {
            case 1 -> throw new IOException("connection reset");
            case 2 -> throw new IllegalStateException("unexpected payload");
            case 3 -> throw new InterruptedException("downstream interrupted");
            default -> {
                return "ok";
            }
        }
    }

    private static void callAndCheckOutcome(LimitedClient<String> client, int n) throws Exception {
        int kind = n % 5;
        if (kind == 4) {
            Thread.currentThread().interrupt(); // tryAcquire throws at once and clears the status
        }
        Class<? extends Throwable> expected = expectedFailure(kind);
        try {
            client.call(Integer.toString(n), LONG_WAIT);
            assertThat(expected).as("request %d", n).isNull();
        } catch (Exception e) {
            assertThat(e).as("request %d", n).isExactlyInstanceOf(expected);
        }
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    private static Class<? extends Throwable> expectedFailure(int kind) {
        return switch (kind) {
            case 1, 2 -> DownstreamException.class;
            case 3, 4 -> InterruptedException.class;
            default -> null;
        };
    }

    private static RejectedCallException catchRejected(Call call) throws Exception {
        try {
            call.run();
        } catch (RejectedCallException e) {
            return e;
        }
        throw new AssertionError("the call was not rejected");
    }

    private static Thread startCalling(LimitedClient<String> client, String request, AtomicReference<Throwable> ended) {
        return Threads.startDaemon(request, () -> {
            try {
                client.call(request, LONG_WAIT);
            } catch (Exception e) {
                ended.set(e);
            }
        });
    }

    private static void joinWithin(Duration bound, Thread... threads) throws InterruptedException {
        for (Thread thread : threads) {
            assertThat(thread.join(bound))
                    .as("%s ended within %s", thread.getName(), bound)
                    .isTrue();
        }
    }

    @FunctionalInterface
    private interface Call {
        void run() throws Exception;
    }

    // A downstream whose calls stay inside until the gate opens; entered counts down as each call arrives.
    private static final class Held {

        final CountDownLatch entered;
        final CountDownLatch gate = new CountDownLatch(1);

        Held(int calls) {
            entered = new CountDownLatch(calls);
        }

        String send(String request) throws InterruptedException {
            entered.countDown();
            if (!gate.await(LONG_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("the test never opened the gate");
            }
            return "ok " + request;
        }
    }
}
