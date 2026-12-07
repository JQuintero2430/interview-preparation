package dev.interview.jvm.m09.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ExplicitGcTest {

    private static final Pattern COUNTS = Pattern.compile("collections before=(\\d+) after=(\\d+)");
    private static final List<String> SMALL_HEAP = List.of("-Xms64m", "-Xmx64m");

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC"})
    @DisplayName(
            "M09 §1 · System.gc() runs a collection by default; with -XX:+DisableExplicitGC the count does not change")
    void disableExplicitGc_turnsSystemGcIntoANoOp(String collector) throws Exception {
        long[] byDefault = counts(collector);
        long[] disabled = counts(collector, "-XX:+DisableExplicitGC");

        assertThat(byDefault[1]).isGreaterThan(byDefault[0]);
        assertThat(disabled[1]).isEqualTo(disabled[0]);
    }

    @Test
    @DisplayName(
            "M09 §1 · under G1, System.gc() is a full pause unless -XX:+ExplicitGCInvokesConcurrent starts a concurrent cycle")
    void g1_explicitGcIsFullUnlessConcurrentIsRequested() throws Exception {
        var full = run("-XX:+UseG1GC", "-Xlog:gc");
        var concurrent = run("-XX:+UseG1GC", "-XX:+ExplicitGCInvokesConcurrent", "-Xlog:gc");

        assertThat(full.lines()).anySatisfy(line -> assertThat(line).contains("Pause Full (System.gc())"));
        assertThat(concurrent.lines())
                .anySatisfy(line -> assertThat(line).contains("Pause Young (Concurrent Start) (System.gc())"))
                .noneSatisfy(line -> assertThat(line).contains("Pause Full"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC"})
    @DisplayName("M09 §1 · direct buffers cycle through an 8 MB limit, but fail with -XX:+DisableExplicitGC")
    void directBuffers_needTheExplicitGcThatDisableExplicitGcRemoves(String collector) throws Exception {
        List<String> options = List.of(collector, "-Xms256m", "-Xmx256m", "-XX:MaxDirectMemorySize=8m");
        var byDefault = ChildJvm.run(DirectBufferProbe.class.getName(), options, List.of());
        var disabled =
                ChildJvm.run(DirectBufferProbe.class.getName(), with(options, "-XX:+DisableExplicitGC"), List.of());

        assertThat(byDefault.lines()).contains("allocated 200 buffers");
        assertThat(disabled.lines())
                .containsExactly("OutOfMemoryError: Cannot reserve 1048576 bytes of direct buffer memory"
                        + " (allocated: 8388608, limit: 8388608)");
    }

    private static long[] counts(String... options) throws Exception {
        var result = run(options);
        assertThat(result.exitCode()).isZero();
        Matcher matcher = result.lines().stream()
                .map(COUNTS::matcher)
                .filter(Matcher::matches)
                .findFirst()
                .orElseThrow();
        return new long[] {Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2))};
    }

    private static ChildJvm.Result run(String... options) throws Exception {
        return ChildJvm.run(ExplicitGcProbe.class.getName(), with(SMALL_HEAP, options), List.of());
    }

    private static List<String> with(List<String> base, String... extra) {
        return Stream.concat(base.stream(), Arrays.stream(extra)).toList();
    }
}
