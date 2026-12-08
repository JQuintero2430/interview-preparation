package dev.interview.jvm.m09.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SoftReferencePolicyTest {

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC"})
    @DisplayName("M09 §7 · HotSpot keeps a recently created soft reference through explicit collections by default;"
            + " with -XX:SoftRefLRUPolicyMSPerMB=0 the next collections clear it")
    void lruPolicy_decidesWhenSoftReferencesAreCleared(String collector) throws Exception {
        var byDefault = run(collector, "gc");
        var zeroPolicy = run(collector, "gc", "-XX:SoftRefLRUPolicyMSPerMB=0");

        assertThat(byDefault.lines()).containsExactly("survived 5 collections");
        assertThat(zeroPolicy.lines()).singleElement().asString().startsWith("cleared after ");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC"})
    @DisplayName("M09 §7 · soft references are cleared before the JVM throws OutOfMemoryError")
    void softReferences_areClearedBeforeOutOfMemoryError(String collector) throws Exception {
        var result = run(collector, "oom");

        assertThat(result.lines()).singleElement().asString().endsWith("soft cleared=true");
    }

    @Test
    @DisplayName("M09 §7 · -Xlog:gc+phases+ref=debug reports reference processing and per-kind discovered counts")
    void referenceProcessing_isVisibleInTheGcLog() throws Exception {
        var result = run("-XX:+UseG1GC", "gc", "-Xlog:gc+phases+ref=debug");

        assertThat(result.lines()).anySatisfy(line -> assertThat(line).contains("Reference Processing:"));
        for (String kind : List.of("SoftReference", "WeakReference", "FinalReference", "PhantomReference")) {
            assertThat(result.lines())
                    .anySatisfy(line -> assertThat(line)
                            .containsPattern(kind + " Discovered: \\d+, Dropped: \\d+, Processed: \\d+"));
        }
    }

    private static ChildJvm.Result run(String collector, String mode, String... extraOptions) throws Exception {
        List<String> options = new ArrayList<>(List.of(collector, "-Xms64m", "-Xmx64m"));
        options.addAll(List.of(extraOptions));
        return ChildJvm.run(SoftReferenceProbe.class.getName(), options, List.of(mode));
    }
}
