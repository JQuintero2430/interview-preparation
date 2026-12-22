package dev.interview.concurrency.m11.s10;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M11 §10: double-checked locking. Asserted as invariants of the lock: the factory runs once and every caller gets
// the same object. What the broken version's racy fast path may return is claimed from JLS §17.4.5 only.
class DoubleCheckedLockingTest {

    private static final int THREADS = 8;
    private static final Duration BOUND = Duration.ofSeconds(5);

    @RepeatedTest(20)
    @DisplayName("M11 §10 · the volatile double-checked holder creates its value once under contention")
    void lazyValue_createsOnceUnderContention() throws InterruptedException {
        AtomicInteger creations = new AtomicInteger();
        LazyValue<PricingRules> lazy = new LazyValue<>(() -> load(creations));

        Set<Object> seen = callAtOnce(lazy::get);

        assertThat(creations).hasValue(1);
        assertThat(seen).hasSize(1);
    }

    @RepeatedTest(20)
    @DisplayName("M11 §10 · the broken double-checked holder also creates once: a creation count cannot catch its bug;"
            + " every non-null result is that one object, and a racing caller may legally get null")
    void brokenLazyValue_alsoCreatesOnce() throws InterruptedException {
        AtomicInteger creations = new AtomicInteger();
        BrokenLazyValue<PricingRules> lazy = new BrokenLazyValue<>(() -> load(creations));

        Set<Object> seen = callAtOnce(lazy::get);

        assertThat(creations).hasValue(1);
        // The JMM permits null from the second racy read, so only the non-null results are constrained: the creating
        // thread always sees its own write, so exactly one distinct object appears.
        assertThat(seen.stream().filter(identity -> ((Identity) identity).target() != null))
                .hasSize(1);
    }

    @Test
    @DisplayName("M11 §10 · the only difference between the two holders' value fields is volatile")
    void valueFields_differOnlyInVolatile() throws NoSuchFieldException {
        int correct = LazyValue.class.getDeclaredField("value").getModifiers();
        int broken = BrokenLazyValue.class.getDeclaredField("value").getModifiers();

        assertThat(Modifier.isVolatile(correct)).isTrue();
        assertThat(Modifier.isVolatile(broken)).isFalse();
        assertThat(correct & ~Modifier.VOLATILE).isEqualTo(broken);
    }

    private static PricingRules load(AtomicInteger creations) {
        creations.incrementAndGet();
        return new PricingRules().load(1, Map.of("books", 10));
    }

    // Releases THREADS platform threads at once through a barrier, each calling getter once; returns the distinct
    // objects they got (identity).
    private static Set<Object> callAtOnce(Supplier<?> getter) throws InterruptedException {
        CyclicBarrier start = new CyclicBarrier(THREADS);
        Set<Object> seen = ConcurrentHashMap.newKeySet();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            threads.add(Thread.ofPlatform().name("m11-s10-caller-" + i).daemon().start(() -> {
                awaitQuietly(start);
                seen.add(new Identity(getter.get()));
            }));
        }
        for (Thread thread : threads) {
            assertThat(thread.join(BOUND)).as(thread.getName() + " ended").isTrue();
        }
        return seen;
    }

    // Wraps a reference so the set compares by identity, not equals.
    private record Identity(Object target) {

        @Override
        public boolean equals(Object other) {
            return other instanceof Identity(Object o) && o == target;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(target);
        }
    }

    private static void awaitQuietly(CyclicBarrier barrier) {
        try {
            barrier.await(BOUND.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted at the start barrier", e);
        } catch (BrokenBarrierException | TimeoutException e) {
            throw new IllegalStateException("a caller never reached the start barrier", e);
        }
    }
}
