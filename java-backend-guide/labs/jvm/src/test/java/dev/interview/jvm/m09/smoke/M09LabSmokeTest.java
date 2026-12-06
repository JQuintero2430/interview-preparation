package dev.interview.jvm.m09.smoke;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class M09LabSmokeTest {

    private static final int MAX_GC_REQUESTS = 20;

    @Test
    @DisplayName("M09 smoke · a child JVM with one active processor picks Serial; with -XX:+UseG1GC it runs G1")
    void collectorChoice_followsProcessorCountAndFlags() throws Exception {
        var oneProcessor =
                ChildJvm.run(CollectorProbe.class.getName(), List.of("-XX:ActiveProcessorCount=1"), List.of());
        var g1 = ChildJvm.run(CollectorProbe.class.getName(), List.of("-XX:+UseG1GC"), List.of());

        assertThat(oneProcessor.exitCode()).isZero();
        assertThat(oneProcessor.lines()).containsExactly("collector: Copy", "collector: MarkSweepCompact");
        assertThat(g1.exitCode()).isZero();
        assertThat(g1.lines()).contains("collector: G1 Young Generation", "collector: G1 Old Generation");
    }

    @Test
    @DisplayName("M09 smoke · -Xlog:gc names the collector in use at start-up")
    void gcLog_namesTheCollector() throws Exception {
        var serial = ChildJvm.run(CollectorProbe.class.getName(), List.of("-XX:+UseSerialGC", "-Xlog:gc"), List.of());
        var parallel =
                ChildJvm.run(CollectorProbe.class.getName(), List.of("-XX:+UseParallelGC", "-Xlog:gc"), List.of());

        assertThat(serial.lines()).anySatisfy(line -> assertThat(line).endsWith("[gc] Using Serial"));
        assertThat(parallel.lines()).anySatisfy(line -> assertThat(line).endsWith("[gc] Using Parallel"));
    }

    @Test
    @DisplayName("M09 smoke · a weakly reachable object is cleared once the collector runs")
    void weakReference_isClearedWhenOnlyWeaklyReachable() {
        WeakReference<Object> weak = new WeakReference<>(new Object());

        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        for (int i = 0; i < MAX_GC_REQUESTS && weak.get() != null && System.nanoTime() < deadline; i++) {
            System.gc(); // a request, not a command: hence the bounded loop
        }

        assertThat(weak.get()).isNull();
    }
}
