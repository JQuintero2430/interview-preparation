package dev.interview.jvm.m09.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.PrintedFlags;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// GC thread counts follow the processor count the JVM sees; -XX:ActiveProcessorCount stands in for a container's
// CPU limit (the java man page: it "overrides the number of CPUs that the VM will use" for GC thread pools).
class GcThreadsTest {

    @ParameterizedTest(name = "{0} processors")
    @ValueSource(ints = {2, 4, 8, 16, 32})
    @DisplayName("M09 §8 · G1's parallel and concurrent GC thread counts follow the processor count")
    void threadCounts_followTheProcessorCount(int processors) throws Exception {
        var printed = PrintedFlags.of(List.of("-XX:+UseG1GC", "-XX:ActiveProcessorCount=" + processors));
        int parallel = Integer.parseInt(printed.get("ParallelGCThreads").value());
        int concurrent = Integer.parseInt(printed.get("ConcGCThreads").value());

        assertThat(parallel).isEqualTo(GcThreadErgonomics.parallelGcThreads(processors));
        assertThat(concurrent).isEqualTo(GcThreadErgonomics.g1ConcGcThreads(parallel));
    }
}
