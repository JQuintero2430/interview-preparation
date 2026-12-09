package dev.interview.jvm.m09.outputs;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// Question-bank claims of M09 (QB-M09-01 onwards). Collection depends on the collector and on start-up flags, so
// each check runs its program in a child JVM with a small fixed heap and an explicit collector.
class Q09OutputsTest {

    private static final List<String> SMALL_HEAP = List.of("-Xms64m", "-Xmx64m");

    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {"-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC", "-XX:+UseZGC", "-XX:+UseShenandoahGC"})
    @DisplayName(
            "Q09.03 · the cycle and the captured local are collected; the screen and the cache entry stay reachable")
    void q09_03(String collector) throws Exception {
        var result = ChildJvm.run(Q09_03.class.getName(), with(collector), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "cycle: collected", "screen: reachable", "cache entry: reachable", "captured local: collected");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"-XX:+UseSerialGC", "-XX:+UseG1GC"})
    @DisplayName("Q09.03 · with -XX:+DisableExplicitGC the retained two stay reachable and the other two may be either")
    void q09_03_withoutExplicitGc(String collector) throws Exception {
        var result = ChildJvm.run(Q09_03.class.getName(), with(collector, "-XX:+DisableExplicitGC"), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).hasSize(4);
        assertThat(result.lines().get(0)).isIn("cycle: collected", "cycle: reachable");
        assertThat(result.lines().get(1)).isEqualTo("screen: reachable");
        assertThat(result.lines().get(2)).isEqualTo("cache entry: reachable");
        assertThat(result.lines().get(3)).isIn("captured local: collected", "captured local: reachable");
    }

    private static List<String> with(String... options) {
        List<String> all = new ArrayList<>(SMALL_HEAP);
        all.addAll(List.of(options));
        return all;
    }
}
