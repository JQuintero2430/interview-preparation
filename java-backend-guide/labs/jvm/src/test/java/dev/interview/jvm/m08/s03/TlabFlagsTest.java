package dev.interview.jvm.m08.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TlabFlagsTest {

    @Test
    @DisplayName("M08 §3 · UseTLAB, DoEscapeAnalysis, EliminateAllocations and EliminateLocks are on by default")
    void allocationOptimizationsAreOnByDefault() throws Exception {
        Map<String, PrintedFlags.Flag> flags = PrintedFlags.of(List.of());

        assertThat(List.of("UseTLAB", "DoEscapeAnalysis", "EliminateAllocations", "EliminateLocks"))
                .allSatisfy(name -> {
                    assertThat(flags.get(name).value()).as(name).isEqualTo("true");
                    assertThat(flags.get(name).origin()).as(name).isEqualTo("default");
                });
    }

    @Test
    @DisplayName("M08 §3 · -Xlog:gc+tlab=debug prints TLAB refills, slow allocations and waste at each collection")
    void tlabStatisticsAreLoggedPerCollection() throws Exception {
        // A small heap and a loop that allocates every Point force several young collections.
        List<String> options = List.of("-Xmx64m", "-Xlog:gc+tlab=debug");
        ChildJvm.Result result = ChildJvm.run(
                AllocationProbe.class.getName(), options, List.of(LoopShape.STORED_IN_STATIC_FIELD.name()));

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .anyMatch(line -> line.contains("[gc,tlab]")
                        && line.contains("TLAB totals:")
                        && line.contains("refills:")
                        && line.contains("slow allocs:")
                        && line.contains("waste:"));
    }
}
