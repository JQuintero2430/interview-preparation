package dev.interview.jvm.m09.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// G1's cycle as -Xlog:gc prints it, for the CacheChurnWorkload in a 128 MB heap: a cache that fits comfortably
// goes through the whole cycle; one that leaves too little free space ends in evacuation failure and a full GC.
class G1CycleTest {

    private static final Pattern YOUNG_PAUSE = Pattern.compile("Pause Young \\(");

    private static List<String> gcLog(String cacheMb, String... extraOptions) throws Exception {
        var options = new java.util.ArrayList<>(List.of("-XX:+UseG1GC", "-Xms128m", "-Xmx128m", "-Xlog:gc"));
        options.addAll(List.of(extraOptions));
        var result = ChildJvm.run(CacheChurnWorkload.class.getName(), options, List.of(cacheMb));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result.lines();
    }

    private static int firstIndexOf(List<String> lines, String fragment) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(fragment)) {
                return i;
            }
        }
        throw new AssertionError("no line contains \"" + fragment + "\"");
    }

    @Test
    @DisplayName("M09 §5 · a G1 log shows young pauses, a concurrent start, Remark, Cleanup and mixed pauses, in order")
    void fullCycle_appearsInOrder() throws Exception {
        var log = gcLog("40");

        int normal = firstIndexOf(log, "Pause Young (Normal)");
        int concurrentStart = firstIndexOf(log, "Pause Young (Concurrent Start)");
        int remark = firstIndexOf(log, "Pause Remark");
        int cleanup = firstIndexOf(log, "Pause Cleanup");
        int prepareMixed = firstIndexOf(log, "Pause Young (Prepare Mixed)");
        int mixed = firstIndexOf(log, "Pause Young (Mixed)");

        assertThat(List.of(normal, concurrentStart, remark, cleanup, prepareMixed, mixed))
                .isSorted();
    }

    @Test
    @DisplayName("M09 §5 · too little free space for the live set ends in evacuation failure, then a full GC")
    void tightHeap_evacuationFailureThenFullGc() throws Exception {
        var log = gcLog("80");

        int failure = firstIndexOf(log, "(Evacuation Failure: Allocation)");
        int full = firstIndexOf(log, "Pause Full (G1 Compaction Pause)");

        assertThat(failure).isLessThan(full);
    }

    @Test
    @DisplayName("M09 §5 · a 1 ms pause goal shrinks the young generation and multiplies young pauses")
    void tinyPauseGoal_multipliesYoungPauses() throws Exception {
        long withDefaultGoal = countYoungPauses(gcLog("30", "-Xms256m", "-Xmx256m"));
        long withTinyGoal = countYoungPauses(gcLog("30", "-Xms256m", "-Xmx256m", "-XX:MaxGCPauseMillis=1"));

        assertThat(withTinyGoal).isGreaterThanOrEqualTo(3 * withDefaultGoal);
    }

    private static long countYoungPauses(List<String> log) {
        return log.stream().filter(line -> YOUNG_PAUSE.matcher(line).find()).count();
    }
}
