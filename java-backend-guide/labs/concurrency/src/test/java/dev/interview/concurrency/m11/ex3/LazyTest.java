package dev.interview.concurrency.m11.ex3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// Exercise 11.3, criteria 1 to 3: every test runs against the solution (Lazy, a sentinel) and the alternative
// (FlagLazy, a volatile flag).
class LazyTest {

    private static final int THREADS = 16;
    private static final int REPETITIONS = 20;
    private static final int FAILURES = 3;

    record Implementation(String name, Function<Supplier<Object>, Supplier<Object>> factory) {

        Supplier<Object> of(Supplier<Object> supplier) {
            return factory.apply(supplier);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Implementation> implementations() {
        return Stream.of(new Implementation("Lazy", Lazy::new), new Implementation("FlagLazy", FlagLazy::new));
    }

    static Stream<Arguments> repeatedImplementations() {
        return implementations()
                .flatMap(impl -> IntStream.rangeClosed(1, REPETITIONS).mapToObj(run -> Arguments.of(impl, run)));
    }

    // (1) one instance, one call

    @ParameterizedTest(name = "[{index}] {0}, run {1}")
    @MethodSource("repeatedImplementations")
    @DisplayName("Ex11.3 · (1) 16 threads released together all get the same instance and the supplier runs once")
    void everyCallerGetsTheSameInstance(Implementation impl, int run) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Supplier<Object> lazy = impl.of(() -> {
            calls.incrementAndGet();
            return new Object();
        });

        List<Object> results = Together.call(THREADS, lazy::get);

        assertThat(calls).hasValue(1);
        assertThat(identities(results)).hasSize(1);
        assertThat(lazy.get()).isSameAs(results.getFirst());
        assertThat(calls).hasValue(1);
    }

    // (2) failures reach the caller, are not cached, and calls never overlap

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.3 · (2) the supplier's exception reaches the caller unchanged and the next get() retries")
    void failureReachesTheCallerAndIsRetried(Implementation impl) {
        IllegalStateException boom = new IllegalStateException("tax table unavailable");
        AtomicInteger calls = new AtomicInteger();
        Supplier<Object> lazy = impl.of(() -> {
            if (calls.incrementAndGet() == 1) {
                throw boom;
            }
            return "tax table";
        });

        assertThatThrownBy(lazy::get).isSameAs(boom);
        assertThat(lazy.get()).isEqualTo("tax table");
        assertThat(lazy.get()).isEqualTo("tax table");
        assertThat(calls).hasValue(2);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.3 · (2) a caller that arrives while the supplier runs waits (BLOCKED), then retries after it"
            + " fails")
    void secondCallerWaitsForTheRunningSupplier(Implementation impl) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Supplier<Object> lazy = impl.of(() -> {
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                awaitQuietly(release);
                throw new IllegalStateException("first call fails");
            }
            return "second call's value";
        });

        CompletableFuture<Object> first = startOn("ex3-first", lazy);
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Object> second = new CompletableFuture<>();
        Thread secondThread =
                Thread.ofPlatform().name("ex3-second").daemon(true).start(() -> complete(second, lazy));
        ThreadStates.awaitState(secondThread, Thread.State.BLOCKED);
        assertThat(calls).as("the second caller has not called the supplier").hasValue(1);

        release.countDown();

        assertThatThrownBy(() -> first.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(IllegalStateException.class);
        assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo("second call's value");
        assertThat(calls).hasValue(2);
    }

    @ParameterizedTest(name = "[{index}] {0}, run {1}")
    @MethodSource("repeatedImplementations")
    @DisplayName("Ex11.3 · (2) with a supplier that fails 3 times, 16 retrying threads never run it twice at once,"
            + " and it succeeds once")
    void failingSupplierNeverRunsConcurrently(Implementation impl, int run) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        Supplier<Object> lazy = impl.of(() -> {
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            try {
                if (calls.incrementAndGet() <= FAILURES) {
                    throw new IllegalStateException("attempt " + calls.get());
                }
                return new Object();
            } finally {
                running.decrementAndGet();
            }
        });

        List<Object> results = Together.call(THREADS, () -> getRetrying(lazy));

        assertThat(maxRunning).hasValue(1);
        assertThat(calls).hasValue(FAILURES + 1);
        assertThat(identities(results)).hasSize(1);
    }

    // (3) null is a value

    @ParameterizedTest(name = "[{index}] {0}, run {1}")
    @MethodSource("repeatedImplementations")
    @DisplayName(
            "Ex11.3 · (3) a null result is cached like any other: 16 threads get null and the supplier runs" + " once")
    void nullIsCachedAsAValue(Implementation impl, int run) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Supplier<Object> lazy = impl.of(() -> {
            calls.incrementAndGet();
            return null;
        });

        List<Object> results = Together.call(THREADS, lazy::get);

        assertThat(results).hasSize(THREADS).containsOnlyNulls();
        assertThat(lazy.get()).isNull();
        assertThat(calls).hasValue(1);
    }

    // helpers

    private static Object getRetrying(Supplier<Object> lazy) {
        while (true) {
            try {
                return lazy.get();
            } catch (IllegalStateException expected) {
                // the supplier failed for this caller; the contract says the next get() retries
            }
        }
    }

    private static Set<Object> identities(List<Object> results) {
        Set<Object> distinct = Collections.newSetFromMap(new IdentityHashMap<>());
        distinct.addAll(new ArrayList<>(results));
        return distinct;
    }

    private static CompletableFuture<Object> startOn(String name, Supplier<Object> lazy) {
        CompletableFuture<Object> outcome = new CompletableFuture<>();
        Thread.ofPlatform().name(name).daemon(true).start(() -> complete(outcome, lazy));
        return outcome;
    }

    private static void complete(CompletableFuture<Object> outcome, Supplier<Object> lazy) {
        try {
            outcome.complete(lazy.get());
        } catch (RuntimeException e) {
            outcome.completeExceptionally(e);
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
