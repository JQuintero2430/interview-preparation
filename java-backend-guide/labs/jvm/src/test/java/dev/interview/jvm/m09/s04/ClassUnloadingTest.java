package dev.interview.jvm.m09.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

// Class unloading per collector: the class of a dropped loader goes away only when a collection that unloads runs.
class ClassUnloadingTest {

    private static final String STOP_THE_WORLD_BUDGET = "20";
    private static final String CONCURRENT_CYCLE_BUDGET = "150";

    private static ChildJvm.Result unload(List<String> options, String maxRequests) throws Exception {
        List<String> all =
                Stream.concat(Stream.of("-Xmx128m"), options.stream()).toList();
        return ChildJvm.run(UnloadProbe.class.getName(), all, List.of(maxRequests));
    }

    static Stream<String> collectors() {
        return Stream.of(
                "-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC", "-XX:+UseZGC", "-XX:+UseShenandoahGC");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("collectors")
    @DisplayName("M09 §4 · every collector unloads the classes of an unreachable class loader")
    void everyCollector_unloadsClasses(String collector) throws Exception {
        var result = unload(List.of(collector), STOP_THE_WORLD_BUDGET);

        assumeFalse(
                result.lines().stream().anyMatch(line -> line.contains("not supported")),
                "collector not built into this JDK");
        assertThat(result.lines()).contains("unloaded=true");
    }

    @Test
    @DisplayName(
            "M09 §4 · G1 unloads classes at the end of a concurrent cycle, unless ClassUnloadingWithConcurrentMark is off")
    void g1ConcurrentCycle_unloadsClasses() throws Exception {
        List<String> concurrentOnly = List.of("-XX:+UseG1GC", "-XX:+ExplicitGCInvokesConcurrent");

        var withUnloading = unload(concurrentOnly, CONCURRENT_CYCLE_BUDGET);
        var withoutUnloading = unload(
                Stream.concat(concurrentOnly.stream(), Stream.of("-XX:-ClassUnloadingWithConcurrentMark"))
                        .toList(),
                STOP_THE_WORLD_BUDGET);

        assertThat(withUnloading.lines()).contains("unloaded=true");
        assertThat(withoutUnloading.lines()).contains("unloaded=false");
    }
}
