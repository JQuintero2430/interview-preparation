package dev.interview.concurrency.m11.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.OptionalInt;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M11 §9: §8's handoff with only the ready flag volatile. Asserted as an invariant: a reader that sees the flag set
// always sees the plain data written before it.
class VolatileHandoffTest {

    private static final int VALUE = 42;
    private static final Duration BOUND = Duration.ofSeconds(5);

    @RepeatedTest(50)
    @DisplayName("M11 §9 · a reader that sees the volatile ready flag also sees the plain data written before it")
    void volatileHandoff_readerThatSeesReadyAlsoSeesData() throws InterruptedException {
        VolatileHandoff handoff = new VolatileHandoff();
        CyclicBarrier start = new CyclicBarrier(2);
        AtomicReference<OptionalInt> seen = new AtomicReference<>();
        Thread reader = Thread.ofPlatform().name("m11-s09-reader").daemon().start(() -> {
            awaitQuietly(start);
            seen.set(pollUntilPresent(handoff));
        });
        Thread writer = Thread.ofPlatform().name("m11-s09-writer").daemon().start(() -> {
            awaitQuietly(start);
            handoff.publish(VALUE);
        });

        assertThat(writer.join(BOUND)).as("writer ended").isTrue();
        assertThat(reader.join(BOUND.plus(BOUND))).as("reader ended").isTrue();
        assertThat(seen.get()).hasValue(VALUE);
    }

    @Test
    @DisplayName("M11 §9 · the volatile handoff refuses 0, the default value every thread may see")
    void publish_refusesTheDefaultValue() {
        assertThatIllegalArgumentException().isThrownBy(() -> new VolatileHandoff().publish(0));
    }

    private static OptionalInt pollUntilPresent(VolatileHandoff handoff) {
        long deadline = System.nanoTime() + BOUND.toNanos();
        OptionalInt value = handoff.poll();
        while (value.isEmpty() && System.nanoTime() - deadline < 0) {
            Thread.onSpinWait();
            value = handoff.poll();
        }
        return value;
    }

    private static void awaitQuietly(CyclicBarrier barrier) {
        try {
            barrier.await(BOUND.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted at the start barrier", e);
        } catch (BrokenBarrierException | TimeoutException e) {
            throw new IllegalStateException("the other thread never reached the start barrier", e);
        }
    }
}
