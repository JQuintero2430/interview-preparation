package dev.interview.concurrency.m12.s10;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class LogShipperTest {

    @Test
    @DisplayName(
            "M12 §10 · a stalled sink fills the bounded queue, then log drops and counts without blocking the caller")
    void stalledSinkDropsInsteadOfGrowing() throws InterruptedException {
        CountDownLatch sinkEntered = new CountDownLatch(1);
        CountDownLatch releaseSink = new CountDownLatch(1);
        ConcurrentLinkedQueue<String> shipped = new ConcurrentLinkedQueue<>();
        LogShipper shipper = new LogShipper(100, 50, batch -> {
            sinkEntered.countDown();
            awaitQuietly(releaseSink); // the downstream is down
            shipped.addAll(batch);
        });
        assertThat(shipper.log("warm-up")).isTrue();
        assertThat(sinkEntered.await(5, TimeUnit.SECONDS)).isTrue();

        // A request thread logs 1,000 lines while the shipper is stuck in the sink.
        AtomicInteger accepted = new AtomicInteger();
        Thread request = Threads.startDaemon("request", () -> {
            for (int i = 0; i < 1_000; i++) {
                if (shipper.log("line-" + i)) {
                    accepted.incrementAndGet();
                }
            }
        });
        Threads.joinAll(Threads.DEFAULT_BOUND, request); // it never waited for the sink

        assertThat(accepted.get()).isEqualTo(100);
        assertThat(shipper.droppedCount()).isEqualTo(900);
        assertThat(shipper.queuedCount()).isEqualTo(100);

        releaseSink.countDown();
        assertThat(shipper.close(Duration.ofSeconds(5))).isTrue();
        List<String> expected = new ArrayList<>(List.of("warm-up"));
        for (int i = 0; i < 100; i++) {
            expected.add("line-" + i);
        }
        assertThat(new ArrayList<>(shipped)).containsExactlyElementsOf(expected);
    }

    @RepeatedTest(20)
    @DisplayName("M12 §10 · LogShipper ships every accepted line exactly once and accepted plus dropped equals logged")
    void acceptedPlusDropped() throws InterruptedException {
        ConcurrentLinkedQueue<String> shipped = new ConcurrentLinkedQueue<>();
        AtomicInteger largestBatch = new AtomicInteger();
        LogShipper shipper = new LogShipper(64, 16, batch -> {
            largestBatch.accumulateAndGet(batch.size(), Math::max);
            shipped.addAll(batch);
        });
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger thread = new AtomicInteger();

        Threads.runConcurrently(4, () -> {
            int t = thread.getAndIncrement();
            for (int i = 0; i < 5_000; i++) {
                if (shipper.log(t + "-" + i)) {
                    accepted.incrementAndGet();
                }
            }
        });

        assertThat(shipper.close(Duration.ofSeconds(5))).isTrue();
        assertThat(accepted.get() + shipper.droppedCount()).isEqualTo(20_000);
        assertThat(new ArrayList<>(shipped)).hasSize(accepted.get()).doesNotHaveDuplicates();
        assertThat(largestBatch.get()).isBetween(1, 16);
    }

    @Test
    @DisplayName("M12 §10 · a sink that throws on one batch loses only that batch, counted, and the shipper keeps"
            + " shipping")
    void failingSinkLosesOnlyItsBatch() throws InterruptedException {
        CountDownLatch firstCall = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        ConcurrentLinkedQueue<String> shipped = new ConcurrentLinkedQueue<>();
        LogShipper shipper = new LogShipper(16, 8, batch -> {
            if (calls.getAndIncrement() == 0) {
                firstCall.countDown();
                throw new IllegalStateException("log store returned 503");
            }
            shipped.addAll(batch);
        });
        assertThat(shipper.log("lost")).isTrue();
        assertThat(firstCall.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(shipper.log("after-1")).isTrue();
        assertThat(shipper.log("after-2")).isTrue();

        assertThat(shipper.close(Duration.ofSeconds(5))).isTrue();
        assertThat(new ArrayList<>(shipped)).containsExactly("after-1", "after-2");
        assertThat(shipper.failedCount()).isEqualTo(1);
        assertThat(shipper.droppedCount()).isZero();
    }

    @Test
    @DisplayName("M12 §10 · LogShipper refuses lines after close")
    void refusesAfterClose() throws InterruptedException {
        LogShipper shipper = new LogShipper(8, 4, batch -> {});
        assertThat(shipper.close(Duration.ofSeconds(5))).isTrue();
        assertThat(shipper.log("late")).isFalse();
        assertThat(shipper.droppedCount()).isEqualTo(1);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
