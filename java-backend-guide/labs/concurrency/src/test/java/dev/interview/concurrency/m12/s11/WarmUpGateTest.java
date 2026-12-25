package dev.interview.concurrency.m12.s11;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class WarmUpGateTest {

    @RepeatedTest(20)
    @DisplayName("M12 §11 · WarmUpGate opens once every step has run and is ready when none failed")
    void opensWhenAllStepsRan() throws InterruptedException {
        AtomicInteger ran = new AtomicInteger();
        List<Runnable> steps = List.of(ran::incrementAndGet, ran::incrementAndGet, ran::incrementAndGet);
        WarmUpGate gate = WarmUpGate.start(steps);
        assertThat(gate.awaitFinished(Duration.ofSeconds(5))).isTrue();
        assertThat(ran).hasValue(3);
        assertThat(gate.ready()).isTrue();
        assertThat(gate.failures()).isEmpty();
    }

    @Test
    @DisplayName("M12 §11 · WarmUpGate still opens when a step throws, records the failure and is not ready")
    void failingStepStillCounts() throws InterruptedException {
        List<Runnable> steps = List.of(() -> {}, () -> {
            throw new IllegalStateException("cache load failed");
        });
        WarmUpGate gate = WarmUpGate.start(steps);
        assertThat(gate.awaitFinished(Duration.ofSeconds(5))).isTrue();
        assertThat(gate.ready()).isFalse();
        assertThat(gate.failures()).singleElement().satisfies(e -> assertThat(e).hasMessage("cache load failed"));
    }

    @Test
    @DisplayName("M12 §11 · WarmUpGate.awaitFinished returns false within its bound while a step hangs")
    void hangingStepTimesOut() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        Runnable hanging = () -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        WarmUpGate gate = WarmUpGate.start(List.of(hanging));
        try {
            long start = System.nanoTime();
            assertThat(gate.awaitFinished(Duration.ofMillis(100))).isFalse();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
            assertThat(gate.ready()).isFalse();
        } finally {
            release.countDown();
        }
        assertThat(gate.awaitFinished(Duration.ofSeconds(5))).isTrue();
    }
}
