package dev.interview.jvm.m10.s06;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R1: a custom event written by application code, recorded in the test JVM and read back from the file.
class CustomEventTest {

    private static final int CALLS = 1_000;

    @Test
    @DisplayName("M10 §6 · an in-process recording captures a custom event with its fields")
    void recordsACustomEventWithItsFields(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("checkout.jfr");
        try (var recording = new Recording()) {
            recording.enable(CheckoutEvent.class).withThreshold(Duration.ZERO);
            recording.start();

            Checkout.place("A-17", 3);

            recording.stop();
            recording.dump(file);
        }

        var checkouts = RecordedEvents.named(file, "dev.interview.Checkout");
        assertThat(checkouts).hasSize(1);
        RecordedEvent checkout = checkouts.getFirst();
        assertThat(checkout.getString("orderId")).isEqualTo("A-17");
        assertThat(checkout.getInt("items")).isEqualTo(3);
        assertThat(checkout.getDuration()).isPositive();
        assertThat(RecordedEvents.topMethod(checkout)).isEqualTo("Checkout.place");
    }

    @Test
    @DisplayName(
            "M10 §6 · the event class's @Threshold keeps fast checkouts out of a recording that does not configure it")
    void thresholdAnnotationFiltersFastCheckouts(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("default-threshold.jfr");
        try (var recording = new Recording()) {
            recording.start();

            for (int i = 0; i < CALLS; i++) {
                Checkout.place("B-" + i, 3);
            }

            recording.stop();
            recording.dump(file);
        }

        // Each call takes microseconds; only a call stretched past 20 ms (a pause, a descheduled thread) is kept.
        assertThat(RecordedEvents.named(file, "dev.interview.Checkout")).hasSizeLessThan(CALLS / 10);
    }

    @Test
    @DisplayName("M10 §6 · without a running recording a custom event is disabled and nothing is written")
    void customEventIsDisabledWithoutARecording() {
        var event = new CheckoutEvent();

        assertThat(event.isEnabled()).isFalse();
        assertThat(event.shouldCommit()).isFalse();
    }
}
