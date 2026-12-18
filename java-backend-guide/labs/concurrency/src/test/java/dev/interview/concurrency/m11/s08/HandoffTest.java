package dev.interview.concurrency.m11.s08;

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

// M11 §8: a writer publishes one value while a reader polls for it, both released by a barrier. The locked version is
// asserted as an invariant (the reader that sees ready always sees the data). The racy version is asserted only
// against the set of results the JLS permits; no test asserts that a stale read or a reordering happens.
class HandoffTest {

    private static final int VALUE = 42;
    private static final Duration BOUND = Duration.ofSeconds(5);
    private static final Duration RACY_POLL_BOUND = Duration.ofMillis(200);

    @RepeatedTest(50)
    @DisplayName("M11 §8 · a monitor unlock and a later lock of the same monitor order the writes")
    void lockedHandoff_readerThatSeesReadyAlsoSeesData() throws InterruptedException {
        OptionalInt seen = handOff(new LockedHandoff(), BOUND);

        assertThat(seen).hasValue(VALUE);
    }

    @RepeatedTest(20)
    @DisplayName("M11 §8 · a racy handoff returns only results the JLS permits: empty, the default 0, or the value")
    void racyHandoff_staysInsideThePermittedSet() throws InterruptedException {
        OptionalInt seen = handOff(new RacyHandoff(), RACY_POLL_BOUND);

        assertThat(seen).isIn(OptionalInt.empty(), OptionalInt.of(0), OptionalInt.of(VALUE));
    }

    @Test
    @DisplayName("M11 §8 · both handoffs refuse 0, the default value every thread may see")
    void publish_refusesTheDefaultValue() {
        assertThatIllegalArgumentException().isThrownBy(() -> new RacyHandoff().publish(0));
        assertThatIllegalArgumentException().isThrownBy(() -> new LockedHandoff().publish(0));
    }

    // Runs one writer and one reader, released together by a barrier. The reader polls until it sees a value or its
    // poll bound runs out, and returns what it saw last. The result travels back through join(), itself an edge.
    private static OptionalInt handOff(Handoff handoff, Duration pollBound) throws InterruptedException {
        CyclicBarrier start = new CyclicBarrier(2);
        AtomicReference<OptionalInt> seen = new AtomicReference<>();
        Thread reader = Thread.ofPlatform().name("m11-s08-reader").daemon().start(() -> {
            awaitQuietly(start);
            seen.set(pollUntilPresent(handoff, pollBound));
        });
        Thread writer = Thread.ofPlatform().name("m11-s08-writer").daemon().start(() -> {
            awaitQuietly(start);
            handoff.publish(VALUE);
        });

        assertThat(writer.join(BOUND)).as("writer ended").isTrue();
        assertThat(reader.join(BOUND.plus(pollBound))).as("reader ended").isTrue();
        return seen.get();
    }

    private static OptionalInt pollUntilPresent(Handoff handoff, Duration bound) {
        long deadline = System.nanoTime() + bound.toNanos();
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
