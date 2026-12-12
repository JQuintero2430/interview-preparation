package dev.interview.jvm.m10.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.support.JdkTool;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import jdk.jfr.Recording;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R1 + R6: JFR's two sampling profilers in the test JVM. A named thread runs one workload whose profile is known
// (PricingWork.quote only computes, PricingWork.labels only allocates); the tests assert that the samples taken on that
// thread name that method. Samples are statistical, so the assertions are invariants over many samples, not counts.
class SamplingProfileTest {

    private static final long RUN_NANOS = Duration.ofMillis(800).toNanos();
    // Event settings use the "<event>#<setting>" names of the jdk.jfr package Javadoc; nothing else is enabled.
    private static final Map<String, String> EXECUTION_SAMPLES =
            Map.of("jdk.ExecutionSample#enabled", "true", "jdk.ExecutionSample#period", "10 ms");
    private static final Map<String, String> ALLOCATION_SAMPLES = Map.of(
            "jdk.ObjectAllocationSample#enabled", "true",
            "jdk.ObjectAllocationSample#throttle", "1000/s",
            "jdk.ObjectAllocationSample#stackTrace", "true");

    @Test
    @DisplayName("M10 §6 · execution samples name the busy method")
    void executionSamplesNameTheBusyMethod(@TempDir Path dir) throws Exception {
        Path file = recordWhileRunning(dir, EXECUTION_SAMPLES, "pricing-worker", SamplingProfileTest::computeQuotes);

        var samples = RecordedEvents.named(file, "jdk.ExecutionSample").stream()
                .filter(sample ->
                        RecordedEvents.threadName(sample, "sampledThread").equals("pricing-worker"))
                .toList();
        long onQuote = samples.stream()
                .filter(sample -> RecordedEvents.topMethod(sample).equals("PricingWork.quote"))
                .count();
        assertThat(samples).hasSizeGreaterThanOrEqualTo(10);
        assertThat(onQuote).isGreaterThan(samples.size() / 2);
    }

    @Test
    @DisplayName("M10 §6 · allocation samples name the allocating method and the allocated class")
    void allocationSamplesNameTheAllocatingMethod(@TempDir Path dir) throws Exception {
        Path file = recordWhileRunning(dir, ALLOCATION_SAMPLES, "label-worker", SamplingProfileTest::renderLabels);

        var samples = RecordedEvents.named(file, "jdk.ObjectAllocationSample").stream()
                .filter(sample ->
                        RecordedEvents.threadName(sample, "eventThread").equals("label-worker"))
                .toList();
        assertThat(samples).isNotEmpty();
        assertThat(samples).anySatisfy(sample -> {
            assertThat(RecordedEvents.topMethod(sample)).isEqualTo("PricingWork.labels");
            assertThat(sample.getClass("objectClass").getName()).isEqualTo("[B"); // byte[] in jfr print
            assertThat(sample.getLong("weight")).isPositive();
        });
    }

    @Test
    @DisplayName("M10 §6 · jfr view hot-methods lists the busy method")
    void jfrViewListsTheBusyMethod(@TempDir Path dir) throws Exception {
        Path file = recordWhileRunning(dir, EXECUTION_SAMPLES, "pricing-worker", SamplingProfileTest::computeQuotes);

        var view = JdkTool.run("jfr", "view", "hot-methods", file.toString());

        assertThat(view.exitCode()).isZero();
        assertThat(view.text()).contains("Java Methods that Execute the Most");
        assertThat(view.text()).contains("dev.interview.jvm.m10.s06.PricingWork.quote(long)");
    }

    // Records only the given settings' events while a named platform thread runs the work to completion.
    private static Path recordWhileRunning(Path dir, Map<String, String> settings, String threadName, Runnable work)
            throws Exception {
        Path file = dir.resolve(threadName + ".jfr");
        try (var recording = new Recording()) {
            recording.setSettings(settings);
            recording.start();
            Thread.ofPlatform().name(threadName).start(work).join();
            recording.stop();
            recording.dump(file);
        }
        return file;
    }

    private static volatile long sink;

    private static void computeQuotes() {
        long end = System.nanoTime() + RUN_NANOS;
        while (System.nanoTime() < end) {
            sink += PricingWork.quote(100_000);
        }
    }

    private static void renderLabels() {
        long end = System.nanoTime() + RUN_NANOS;
        while (System.nanoTime() < end) {
            sink += PricingWork.labels(10_000);
        }
    }
}
