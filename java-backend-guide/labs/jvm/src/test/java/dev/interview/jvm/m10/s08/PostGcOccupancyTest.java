package dev.interview.jvm.m10.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// R4 + R1: the post-collection occupancy of the old generation, read with MemoryPoolMXBean.getCollectionUsage() in a
// child with a fixed collector. Margins are wide: 1 MB is retained per round, and the test asks for half of that.
class PostGcOccupancyTest {

    private static final long MB = 1024 * 1024;

    @Test
    @DisplayName("M10 §8 · old-generation usage after collection keeps rising with a leak and stays flat without it")
    void leakRisesSteadyStaysFlat() throws Exception {
        List<Long> leak = rounds("leak");
        List<Long> steady = rounds("steady");

        assertThat(leak).hasSize(OccupancyProbe.ROUNDS);
        for (int i = 1; i < leak.size(); i++) {
            assertThat(leak.get(i) - leak.get(i - 1))
                    .as("leak, round %d", i + 1)
                    .isGreaterThan(MB / 2);
        }
        // steady: the old generation moves up and down as surviving objects are compacted into it, but its peak in
        // the second half of the run is no higher than in the first half: a bounded working set, not a trend
        int half = steady.size() / 2;
        assertThat(peak(steady.subList(half, steady.size())))
                .as("steady, second half vs first half %s", steady)
                .isLessThanOrEqualTo(peak(steady.subList(0, half)) + MB / 2);
    }

    @Test
    @DisplayName("M10 §8 · the old-generation pool supports collection usage under Serial, Parallel, G1 and ZGC")
    void collectionUsageAvailable() throws Exception {
        for (String collector : List.of("-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC", "-XX:+UseZGC")) {
            var result = ChildJvm.run(OccupancyProbe.class.getName(), List.of("-Xmx64m", collector), List.of("steady"));
            assertThat(result.exitCode()).as(collector).isZero();
        }
    }

    private static long peak(List<Long> values) {
        return values.stream().mapToLong(Long::longValue).max().orElseThrow();
    }

    private static List<Long> rounds(String mode) throws Exception {
        var result =
                ChildJvm.run(OccupancyProbe.class.getName(), List.of("-Xmx64m", "-XX:+UseSerialGC"), List.of(mode));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result.lines().stream()
                .filter(line -> line.startsWith("round "))
                .map(line -> Long.parseLong(line.split(" ")[2]))
                .toList();
    }
}
