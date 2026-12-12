package dev.interview.jvm.m10.s06;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R1: JEP 520 (Java 25). A filter names a method; JFR instruments it while the recording runs and counts every call
// (jdk.MethodTiming) and records each one with its stack (jdk.MethodTrace). Exact counts, unlike samples.
class MethodTimingTest {

    private static final int CALLS = 1_234;
    private static final String FILTER = PricingWork.class.getName() + "::quote";

    @Test
    @DisplayName("M10 §6 · method timing and tracing count every call of a filtered method without code changes")
    void methodTimingCountsEveryCall(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("timing.jfr");
        try (var recording = new Recording()) {
            recording.setSettings(Map.of(
                    "jdk.MethodTiming#enabled", "true",
                    "jdk.MethodTiming#filter", FILTER,
                    "jdk.MethodTrace#enabled", "true",
                    "jdk.MethodTrace#filter", FILTER,
                    "jdk.MethodTrace#threshold", "0 ms"));
            recording.start();
            for (int i = 0; i < CALLS; i++) {
                PricingWork.quote(i);
            }
            recording.stop();
            recording.dump(file);
        }

        long invocations = RecordedEvents.named(file, "jdk.MethodTiming").stream()
                .mapToLong(timing -> timing.getLong("invocations"))
                .max()
                .orElseThrow();
        var traces = RecordedEvents.named(file, "jdk.MethodTrace");
        assertThat(invocations).isEqualTo(CALLS);
        assertThat(traces).hasSize(CALLS);
        assertThat(traces).allSatisfy(trace -> assertThat(methodName(trace)).isEqualTo("quote"));
    }

    private static String methodName(RecordedEvent trace) {
        return trace.getValue("method.name");
    }
}
