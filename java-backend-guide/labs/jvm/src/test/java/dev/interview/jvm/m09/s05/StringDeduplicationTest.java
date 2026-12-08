package dev.interview.jvm.m09.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// -XX:+UseStringDeduplication under each JDK 25 collector: two equal Strings built separately end up sharing one
// backing array (String.value, read reflectively in the child JVM).
class StringDeduplicationTest {

    private static ChildJvm.Result probe(String collector, String deduplication) throws Exception {
        return ChildJvm.run(
                DedupProbe.class.getName(),
                List.of(collector, "-Xmx256m", deduplication, "--add-opens", "java.base/java.lang=ALL-UNNAMED"),
                List.of());
    }

    @Test
    @DisplayName("M09 §5 · without -XX:+UseStringDeduplication equal Strings keep separate arrays")
    void offByDefault() throws Exception {
        var result = probe("-XX:+UseG1GC", "-XX:-UseStringDeduplication");

        assertThat(result.lines()).contains("shared before: false", "shared after: false");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {"-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC", "-XX:+UseZGC", "-XX:+UseShenandoahGC"})
    @DisplayName("M09 §5 · every Java 25 collector deduplicates strings with -XX:+UseStringDeduplication")
    void everyCollector_deduplicates(String collector) throws Exception {
        var result = probe(collector, "-XX:+UseStringDeduplication");
        assumeFalse(
                result.lines().stream().anyMatch(line -> line.contains("not supported")),
                "collector not built into this JDK");

        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        assertThat(result.lines()).contains("shared before: false", "shared after: true");
    }
}
