package dev.interview.concurrency.m12.ex3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Exercise 12.3: one test (or more) per acceptance criterion, each named "Ex12.3 · (k) …". Callers start together at
// a barrier, a load is held inside the loader with a latch, waiting callers are found with bounded state polls, and
// every thread a test starts is a daemon joined with a bound (M12 plan §1).
class MemoizerTest {

    private static final Duration BOUND = Duration.ofSeconds(5);
    private static final Duration QUICK = Duration.ofSeconds(2);

    // A value made by one load; tests compare instances to prove that callers share one load's result.
    record Loaded(String key, int version) {}

    // A loader that counts its runs and holds the first load (version 1) of the chosen key until the gate opens.
    static final class HeldLoader implements Loader<String, Loaded> {

        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch gate = new CountDownLatch(1);
        final AtomicInteger loads = new AtomicInteger();
        private final String heldKey;

        HeldLoader(String heldKey) {
            this.heldKey = heldKey;
        }

        @Override
        public Loaded load(String key) throws InterruptedException {
            int version = loads.incrementAndGet();
            if (version == 1 && key.equals(heldKey)) {
                entered.countDown();
                gate.await();
            }
            return new Loaded(key, version);
        }

        void awaitEntered() throws InterruptedException {
            assertThat(entered.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        }
    }

    // (1) ------------------------------------------------------------------------------------------------------------

    @RepeatedTest(20)
    @DisplayName("Ex12.3 · (1) 16 callers asking for one key at the same moment cause one load and share its value")
    void sixteenCallersOneLoad() throws InterruptedException {
        AtomicInteger loads = new AtomicInteger();
        Memoizer<String, Loaded> memo = new Memoizer<>(key -> {
            int version = loads.incrementAndGet();
            for (int i = 0; i < 50; i++) {
                Thread.yield(); // stay inside a little, so callers arrive during the load
            }
            return new Loaded(key, version);
        });
        Queue<Loaded> seen = new ConcurrentLinkedQueue<>();

        Callers.run(16, BOUND, caller -> seen.add(memo.get("sku-1")));

        assertThat(loads.get()).isEqualTo(1);
        assertThat(seen).hasSize(16);
        Loaded first = seen.peek();
        assertThat(seen).allSatisfy(value -> assertThat(value).isSameAs(first));
        assertThat(memo.metrics().snapshot()).isEqualTo(new LoadMetrics.Snapshot(15, 1, 0));
    }

    @Test
    @DisplayName("Ex12.3 · (1) callers that arrive during a load wait for it instead of loading again")
    void callersJoinTheLoadInFlight() throws InterruptedException {
        HeldLoader loader = new HeldLoader("sku-1");
        Memoizer<String, Loaded> memo = new Memoizer<>(loader);
        Attempt<Loaded> loading = Attempt.start("loading", () -> memo.get("sku-1"));
        loader.awaitEntered();

        List<Attempt<Loaded>> waiters = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Attempt<Loaded> waiter = Attempt.start("waiter-" + i, () -> memo.get("sku-1"));
            ThreadStates.awaitState(waiter.thread(), Thread.State.WAITING); // parked in the future's get()
            waiters.add(waiter);
        }
        assertThat(memo.metrics().snapshot()).isEqualTo(new LoadMetrics.Snapshot(4, 1, 0));
        loader.gate.countDown();

        Loaded value = loading.result(BOUND);
        for (Attempt<Loaded> waiter : waiters) {
            assertThat(waiter.result(BOUND)).isSameAs(value);
        }
        assertThat(loader.loads.get()).isEqualTo(1);
    }

    // (2) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex12.3 · (2) a slow load of key A does not delay key B, even when A and B share a bin")
    void slowLoadDoesNotDelayAnotherKeyInTheSameBin() throws InterruptedException {
        CollidingKey a = new CollidingKey("a", 7);
        CollidingKey b = new CollidingKey("b", 7);
        CountDownLatch insideA = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        Memoizer<CollidingKey, String> memo = new Memoizer<>(key -> {
            if (key.equals(a)) {
                insideA.countDown();
                releaseA.await();
            }
            return "value of " + key.name();
        });

        Attempt<String> loadingA = Attempt.start("loading-a", () -> memo.get(a));
        try {
            assertThat(insideA.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
            assertThat(a.hashCode()).isEqualTo(b.hashCode());
            // A is still loading; B is loaded and returned without waiting for it.
            assertThat(assertTimeoutPreemptively(QUICK, () -> memo.get(b))).isEqualTo("value of b");
            assertThat(memo.contains(a)).isTrue();
        } finally {
            releaseA.countDown();
        }
        assertThat(loadingA.result(BOUND)).isEqualTo("value of a");
    }

    @Test
    @DisplayName("Ex12.3 · (2) contrast: a slow function inside computeIfAbsent blocks another key of the same bin")
    void computeIfAbsentBlocksTheSameBin() throws InterruptedException {
        CollidingKey a = new CollidingKey("a", 7);
        CollidingKey b = new CollidingKey("b", 7);
        CountDownLatch insideA = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        ConcurrentHashMap<CollidingKey, String> map = new ConcurrentHashMap<>();

        Attempt<String> loadingA = Attempt.start(
                "compute-a",
                () -> map.computeIfAbsent(a, key -> {
                    insideA.countDown();
                    awaitQuietly(releaseA);
                    return "value of a";
                }));
        Attempt<String> loadingB;
        try {
            assertThat(insideA.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
            loadingB = Attempt.start("compute-b", () -> map.computeIfAbsent(b, key -> "value of b"));
            ThreadStates.awaitState(loadingB.thread(), Thread.State.BLOCKED); // on A's bin lock
        } finally {
            releaseA.countDown();
        }
        assertThat(loadingA.result(BOUND)).isEqualTo("value of a");
        assertThat(loadingB.result(BOUND)).isEqualTo("value of b");
    }

    // (3) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex12.3 · (3) a failed load is not cached: the caller gets the cause and the next call loads again")
    void failedLoadIsNotCached() throws Exception {
        IOException outage = new IOException("database unavailable");
        AtomicInteger loads = new AtomicInteger();
        Memoizer<String, String> memo = new Memoizer<>(key -> {
            if (loads.incrementAndGet() == 1) {
                throw outage;
            }
            return "value of " + key;
        });

        assertThatThrownBy(() -> memo.get("sku-1"))
                .isInstanceOf(LoadException.class)
                .hasMessage("loading sku-1 failed: java.io.IOException: database unavailable")
                .cause()
                .isSameAs(outage);
        assertThat(memo.contains("sku-1")).isFalse();

        assertThat(memo.get("sku-1")).isEqualTo("value of sku-1");
        assertThat(loads.get()).isEqualTo(2);
        assertThat(memo.metrics().snapshot()).isEqualTo(new LoadMetrics.Snapshot(0, 2, 1));
    }

    @Test
    @DisplayName("Ex12.3 · (3) every caller waiting for a failed load gets the same cause, and nothing stays cached")
    void waitersOfAFailedLoadGetTheCause() throws Exception {
        IOException outage = new IOException("timeout");
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger loads = new AtomicInteger();
        Memoizer<String, String> memo = new Memoizer<>(key -> {
            if (loads.incrementAndGet() == 1) {
                inside.countDown();
                release.await();
                throw outage;
            }
            return "value of " + key;
        });

        Attempt<String> loading = Attempt.start("loading", () -> memo.get("sku-1"));
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        List<Attempt<String>> waiters = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Attempt<String> waiter = Attempt.start("waiter-" + i, () -> memo.get("sku-1"));
            ThreadStates.awaitState(waiter.thread(), Thread.State.WAITING);
            waiters.add(waiter);
        }
        release.countDown();

        assertThat(loading.thrown(BOUND))
                .isInstanceOf(LoadException.class)
                .cause()
                .isSameAs(outage);
        for (Attempt<String> waiter : waiters) {
            assertThat(waiter.thrown(BOUND))
                    .isInstanceOf(LoadException.class)
                    .cause()
                    .isSameAs(outage);
        }
        assertThat(memo.contains("sku-1")).isFalse();
        assertThat(memo.get("sku-1")).isEqualTo("value of sku-1");
        assertThat(memo.metrics().snapshot()).isEqualTo(new LoadMetrics.Snapshot(4, 2, 1));
    }

    @Test
    @DisplayName("Ex12.3 · (3) a loader that throws CancellationException: waiters get a LoadException with that same"
            + " cause, like the loader's caller")
    void waitersOfACancelledLoadGetTheSameCause() throws Exception {
        assertWaitersShareTheLoadersCause(new CancellationException("source cancelled the read"));
    }

    @Test
    @DisplayName("Ex12.3 · (3) a loader that throws CompletionException: waiters get that same exception as the cause,"
            + " not its unwrapped cause")
    void waitersOfACompletionExceptionGetTheSameCause() throws Exception {
        assertWaitersShareTheLoadersCause(new CompletionException(new IOException("timeout")));
    }

    private static void assertWaitersShareTheLoadersCause(RuntimeException thrown) throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Memoizer<String, String> memo = new Memoizer<>(key -> {
            inside.countDown();
            release.await();
            throw thrown;
        });

        Attempt<String> loading = Attempt.start("loading", () -> memo.get("sku-1"));
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        Attempt<String> waiter = Attempt.start("waiter", () -> memo.get("sku-1"));
        ThreadStates.awaitState(waiter.thread(), Thread.State.WAITING);
        release.countDown();

        assertThat(loading.thrown(BOUND))
                .isInstanceOf(LoadException.class)
                .cause()
                .isSameAs(thrown);
        assertThat(waiter.thrown(BOUND))
                .isInstanceOf(LoadException.class)
                .cause()
                .isSameAs(thrown);
        assertThat(memo.contains("sku-1")).isFalse();
    }

    @RepeatedTest(20)
    @DisplayName("Ex12.3 · (3) a waiter that sees the failure and calls get again starts a new load")
    void aWaiterRetryingAfterTheFailureLoadsAgain() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger loads = new AtomicInteger();
        Memoizer<String, String> memo = new Memoizer<>(key -> {
            if (loads.incrementAndGet() == 1) {
                inside.countDown();
                release.await();
                throw new IOException("timeout");
            }
            return "value of " + key;
        });

        Attempt<String> loading = Attempt.start("loading", () -> memo.get("sku-1"));
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        Attempt<String> retrying = Attempt.start("retrying", () -> {
            try {
                return memo.get("sku-1");
            } catch (LoadException e) {
                return memo.get("sku-1"); // at once, while the failing caller may still be unwinding
            }
        });
        ThreadStates.awaitState(retrying.thread(), Thread.State.WAITING);
        release.countDown();

        assertThat(retrying.result(BOUND)).isEqualTo("value of sku-1");
        assertThat(loading.thrown(BOUND)).isInstanceOf(LoadException.class);
        assertThat(loads.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("Ex12.3 · (3) a loader that returns null is a failed load: NullPointerException cause, nothing cached")
    void nullIsAFailedLoad() {
        Memoizer<String, String> memo = new Memoizer<>(key -> null);

        assertThatThrownBy(() -> memo.get("unknown"))
                .isInstanceOf(LoadException.class)
                .cause()
                .isInstanceOf(NullPointerException.class)
                .hasMessage("the loader returned null");
        assertThat(memo.contains("unknown")).isFalse();
        assertThat(memo.metrics().snapshot()).isEqualTo(new LoadMetrics.Snapshot(0, 1, 1));
    }

    @Test
    @DisplayName("Ex12.3 · (3) an Error from the loader reaches its caller unwrapped and still releases the waiters")
    void anErrorReleasesTheWaiters() throws InterruptedException {
        StackOverflowError overflow = new StackOverflowError("deep");
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Memoizer<String, String> memo = new Memoizer<>(key -> {
            inside.countDown();
            release.await();
            throw overflow;
        });

        Attempt<String> loading = Attempt.start("loading", () -> memo.get("sku-1"));
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        Attempt<String> waiter = Attempt.start("waiter", () -> memo.get("sku-1"));
        ThreadStates.awaitState(waiter.thread(), Thread.State.WAITING);
        release.countDown();

        assertThat(loading.thrown(BOUND)).isSameAs(overflow);
        assertThat(waiter.thrown(BOUND))
                .isInstanceOf(LoadException.class)
                .cause()
                .isSameAs(overflow);
        assertThat(memo.contains("sku-1")).isFalse();
    }

    @Test
    @DisplayName("Ex12.3 · (3) a loader interrupted inside the load fails it and the caller's interrupt status is kept")
    void anInterruptedLoadKeepsTheStatus() throws InterruptedException {
        Memoizer<String, String> memo = new Memoizer<>(key -> {
            throw new InterruptedException("load interrupted");
        });
        AtomicReference<Boolean> interruptedAfter = new AtomicReference<>();

        Attempt<String> loading = Attempt.start("loading", () -> {
            try {
                return memo.get("sku-1");
            } finally {
                interruptedAfter.set(Thread.currentThread().isInterrupted());
            }
        });

        assertThat(loading.thrown(BOUND))
                .isInstanceOf(LoadException.class)
                .cause()
                .isInstanceOf(InterruptedException.class);
        assertThat(interruptedAfter.get()).isTrue();
        assertThat(memo.contains("sku-1")).isFalse();
    }

    // (4) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex12.3 · (4) a loader that asks the memoizer for other keys works: recursive fib(90), no exception")
    void loaderMayAskForOtherKeys() throws Exception {
        AtomicInteger loads = new AtomicInteger();
        Memoizer<Integer, Long> fib = recursiveFibonacci(loads);

        assertThat(fib.get(90)).isEqualTo(2_880_067_194_370_816_120L);
        assertThat(loads.get()).isEqualTo(91); // keys 0 to 90, each loaded once
    }

    @RepeatedTest(10)
    @DisplayName("Ex12.3 · (4) 8 threads computing a recursive fib(60) together load each key once and agree")
    void recursiveLoadsFromManyThreads() throws InterruptedException {
        AtomicInteger loads = new AtomicInteger();
        Memoizer<Integer, Long> fib = recursiveFibonacci(loads);
        Queue<Long> results = new ConcurrentLinkedQueue<>();

        Callers.run(8, BOUND, caller -> results.add(fib.get(60)));

        assertThat(results).hasSize(8).containsOnly(1_548_008_755_920L);
        assertThat(loads.get()).isEqualTo(61);
    }

    @Test
    @DisplayName(
            "Ex12.3 · (4) a nested load of a key in the same bin works; inside computeIfAbsent it is a Recursive update")
    void nestedLoadInTheSameBin() throws Exception {
        CollidingKey order = new CollidingKey("order", 7);
        CollidingKey customer = new CollidingKey("customer", 7);
        AtomicReference<Memoizer<CollidingKey, String>> self = new AtomicReference<>();
        self.set(new Memoizer<>(
                key -> key.equals(order) ? "order of " + self.get().get(customer) : "alice"));

        assertThat(self.get().get(order)).isEqualTo("order of alice");
        assertThat(self.get().contains(customer)).isTrue();

        ConcurrentHashMap<CollidingKey, String> map = new ConcurrentHashMap<>();
        assertThatThrownBy(() -> map.computeIfAbsent(
                        order, key -> "order of " + map.computeIfAbsent(customer, inner -> "alice")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Recursive update");
    }

    // (5) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex12.3 · (5) invalidate during a load: the old load finishes for its caller and is not put back")
    void invalidateDuringALoadDoesNotResurrectIt() throws Exception {
        HeldLoader loader = new HeldLoader("price");
        Memoizer<String, Loaded> memo = new Memoizer<>(loader);
        Attempt<Loaded> oldLoad = Attempt.start("old-load", () -> memo.get("price"));
        loader.awaitEntered();

        memo.invalidate("price"); // the price changed while version 1 was being read
        assertThat(memo.contains("price")).isFalse();
        Loaded fresh = memo.get("price"); // a new load, not held
        assertThat(fresh.version()).isEqualTo(2);

        loader.gate.countDown(); // only now does the old load finish
        assertThat(oldLoad.result(BOUND).version()).isEqualTo(1); // its own caller still gets its own result
        assertThat(memo.get("price")).isSameAs(fresh); // the finished old load did not overwrite the newer entry
        assertThat(loader.loads.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("Ex12.3 · (5) an invalidated load that then fails does not remove the newer entry")
    void failingOldLoadKeepsTheNewEntry() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger loads = new AtomicInteger();
        Memoizer<String, Loaded> memo = new Memoizer<>(key -> {
            int version = loads.incrementAndGet();
            if (version == 1) {
                inside.countDown();
                release.await();
                throw new IOException("read timed out");
            }
            return new Loaded(key, version);
        });
        Attempt<Loaded> oldLoad = Attempt.start("old-load", () -> memo.get("price"));
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();

        memo.invalidate("price");
        Loaded fresh = memo.get("price");
        release.countDown();

        assertThat(oldLoad.thrown(BOUND)).isInstanceOf(LoadException.class);
        assertThat(memo.contains("price")).isTrue(); // remove(key, oldFuture) did not match the new future
        assertThat(memo.get("price")).isSameAs(fresh);
        assertThat(loads.get()).isEqualTo(2);
    }

    // (6) ------------------------------------------------------------------------------------------------------------

    @RepeatedTest(20)
    @DisplayName("Ex12.3 · (6) hits + misses equal the calls, misses the loads and failures the failed loads")
    void metricsAddUp() throws InterruptedException {
        int keys = 10;
        AtomicIntegerArray attempts = new AtomicIntegerArray(keys);
        AtomicInteger loads = new AtomicInteger();
        AtomicInteger failedLoads = new AtomicInteger();
        Memoizer<Integer, String> memo = new Memoizer<>(key -> {
            loads.incrementAndGet();
            if (key % 2 == 1 && attempts.incrementAndGet(key) == 1) {
                failedLoads.incrementAndGet(); // every odd key fails on its first load
                throw new IOException("first load of " + key);
            }
            return "value of " + key;
        });
        AtomicLong served = new AtomicLong();
        AtomicLong failedCalls = new AtomicLong();

        Callers.run(16, BOUND, caller -> {
            for (int i = 0; i < 200; i++) {
                int key = (caller + i) % keys;
                if (i % 50 == 49) {
                    memo.invalidate(key); // forces some reloads while others read
                }
                try {
                    assertThat(memo.get(key)).isEqualTo("value of " + key);
                    served.incrementAndGet();
                } catch (LoadException e) {
                    failedCalls.incrementAndGet();
                }
            }
        });

        LoadMetrics.Snapshot snapshot = memo.metrics().snapshot();
        assertThat(snapshot.calls()).isEqualTo(16 * 200).isEqualTo(served.get() + failedCalls.get());
        assertThat(snapshot.misses()).isEqualTo(loads.get());
        assertThat(snapshot.loadFailures()).isEqualTo(failedLoads.get()).isEqualTo(5);
        assertThat(failedCalls.get()).isGreaterThanOrEqualTo(snapshot.loadFailures()); // waiters see failures too
    }

    // ----------------------------------------------------------------------------------------------------------------

    // fib(k) for k >= 2 asks the same memoizer for k - 1 and k - 2 from inside its loader.
    private static Memoizer<Integer, Long> recursiveFibonacci(AtomicInteger loads) {
        AtomicReference<Memoizer<Integer, Long>> self = new AtomicReference<>();
        self.set(new Memoizer<>(k -> {
            loads.incrementAndGet();
            return k < 2 ? (long) k : self.get().get(k - 1) + self.get().get(k - 2);
        }));
        return self.get();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
