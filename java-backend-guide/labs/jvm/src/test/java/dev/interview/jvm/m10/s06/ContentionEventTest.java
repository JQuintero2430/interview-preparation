package dev.interview.jvm.m10.s06;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import jdk.jfr.Recording;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R1: lock contention recorded as a jdk.JavaMonitorEnter event. One thread holds the monitor; a second thread is
// made to block on it (the test waits until its state is BLOCKED, no sleeps), then the first thread lets go.
class ContentionEventTest {

    // The monitor whose class the event must name.
    static final class StockLedger {}

    @Test
    @DisplayName("M10 §6 · contention shows as JavaMonitorEnter events naming the monitor class and the owner")
    void contentionIsRecordedAsJavaMonitorEnter(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("contention.jfr");
        try (var recording = new Recording()) {
            recording
                    .enable("jdk.JavaMonitorEnter")
                    .withThreshold(Duration.ZERO)
                    .withStackTrace();
            recording.start();

            contend(new StockLedger());

            recording.stop();
            recording.dump(file);
        }

        var onLedger = RecordedEvents.named(file, "jdk.JavaMonitorEnter").stream()
                .filter(event -> event.getClass("monitorClass").getName().equals(StockLedger.class.getName()))
                .toList();
        assertThat(onLedger).hasSize(1);
        var event = onLedger.getFirst();
        assertThat(RecordedEvents.threadName(event, "eventThread")).isEqualTo("ledger-reader");
        assertThat(RecordedEvents.threadName(event, "previousOwner")).isEqualTo("ledger-writer");
        assertThat(event.getDuration()).isPositive();
    }

    private static void contend(Object monitor) throws InterruptedException {
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Thread writer = Thread.ofPlatform().name("ledger-writer").start(() -> {
            synchronized (monitor) {
                held.countDown();
                awaitQuietly(release);
            }
        });
        held.await();
        Thread reader = Thread.ofPlatform().name("ledger-reader").start(() -> {
            synchronized (monitor) {
                monitor.hashCode();
            }
        });
        while (reader.getState() != Thread.State.BLOCKED) {
            Thread.onSpinWait();
        }
        release.countDown();
        writer.join();
        reader.join();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
