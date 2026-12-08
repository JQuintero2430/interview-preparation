package dev.interview.jvm.m09.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Humongous allocations under G1 with a fixed region size, observed through the gc+heap "Humongous regions: X->Y"
// line that G1 prints for every pause (X before the pause, Y after it).
class HumongousAllocationTest {

    private static final Pattern HUMONGOUS = Pattern.compile("GC\\((\\d+)\\) Humongous regions: (\\d+)->(\\d+)");
    private static final Pattern YOUNG_PAUSE = Pattern.compile("GC\\((\\d+)\\) Pause Young");
    // A byte[] has a 16-byte header with compressed class pointers (08 §2), so this length is exactly 512 KB.
    private static final int HALF_A_MEGABYTE_ARRAY = 512 * 1024 - 16;

    private record Transition(int gcId, int before, int after, boolean youngPause) {}

    private record Run(List<String> lines, List<Transition> transitions) {}

    private static List<Transition> run(String regionSize, String kind, int length, int count) throws Exception {
        return runWithLog(regionSize, kind, length, count).transitions();
    }

    private static Run runWithLog(String regionSize, String kind, int length, int count) throws Exception {
        var result = ChildJvm.run(
                HumongousProbe.class.getName(),
                List.of(
                        "-XX:+UseG1GC",
                        "-Xms64m",
                        "-Xmx64m",
                        "-XX:G1HeapRegionSize=" + regionSize,
                        "-Xlog:gc,gc+heap=info"),
                List.of(kind, String.valueOf(length), String.valueOf(count)));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        Set<Integer> youngPauses = result.lines().stream()
                .map(YOUNG_PAUSE::matcher)
                .filter(Matcher::find)
                .map(m -> Integer.parseInt(m.group(1)))
                .collect(Collectors.toSet());
        var transitions = result.lines().stream()
                .map(HUMONGOUS::matcher)
                .filter(Matcher::find)
                .map(m -> {
                    int gcId = Integer.parseInt(m.group(1));
                    return new Transition(
                            gcId,
                            Integer.parseInt(m.group(2)),
                            Integer.parseInt(m.group(3)),
                            youngPauses.contains(gcId));
                })
                .toList();
        return new Run(result.lines(), transitions);
    }

    private static boolean sawHumongous(List<Transition> transitions) {
        return transitions.stream().anyMatch(t -> t.before() > 0);
    }

    @Test
    @DisplayName("M09 §5 · an array larger than half a region is a humongous allocation")
    void arrayAboveHalfARegion_isHumongous() throws Exception {
        var large = runWithLog("1m", "bytes", 600 * 1024, 500);
        var small = run("1m", "bytes", 400 * 1024, 500);

        assertThat(sawHumongous(large.transitions())).isTrue();
        assertThat(large.lines()).anySatisfy(line -> assertThat(line).contains("(G1 Humongous Allocation)"));
        assertThat(small).isNotEmpty();
        assertThat(sawHumongous(small)).isFalse();
    }

    @Test
    @DisplayName("M09 §5 · exactly half a region is not humongous; eight bytes more is")
    void threshold_isStrictlyMoreThanHalf() throws Exception {
        var exactlyHalf = run("1m", "bytes", HALF_A_MEGABYTE_ARRAY, 500);
        var justAbove = run("1m", "bytes", HALF_A_MEGABYTE_ARRAY + 1, 500);

        assertThat(sawHumongous(exactlyHalf)).isFalse();
        assertThat(sawHumongous(justAbove)).isTrue();
    }

    @Test
    @DisplayName("M09 §5 · a 600 KB array is humongous with 1 MB regions and not with 2 MB regions")
    void largerRegions_absorbTheSameArray() throws Exception {
        assertThat(sawHumongous(run("1m", "bytes", 600 * 1024, 500))).isTrue();
        assertThat(sawHumongous(run("2m", "bytes", 600 * 1024, 500))).isFalse();
    }

    @Test
    @DisplayName("M09 §5 · dead humongous primitive arrays are reclaimed at young pauses; object arrays are not")
    void eagerReclaim_onlyForPrimitiveArrays() throws Exception {
        // 140,000 compressed references: about 560 KB, humongous at 1 MB regions, like the 600 KB byte[].
        var primitive = run("1m", "bytes", 600 * 1024, 500);
        var references = run("1m", "objects", 140_000, 500);

        assertThat(primitive.stream().filter(Transition::youngPause))
                .anySatisfy(t -> assertThat(t.after()).isLessThan(t.before()));
        assertThat(sawHumongous(references)).isTrue();
        assertThat(references.stream().filter(Transition::youngPause))
                .isNotEmpty()
                .allSatisfy(t -> assertThat(t.after()).isEqualTo(t.before()));
    }
}
