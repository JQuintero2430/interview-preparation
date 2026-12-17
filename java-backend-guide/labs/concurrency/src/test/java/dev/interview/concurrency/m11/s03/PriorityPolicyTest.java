package dev.interview.concurrency.m11.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.concurrency.support.ChildJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PriorityPolicyTest {

    @BeforeEach
    void linuxOnly() {
        assumeTrue(System.getProperty("os.name").equals("Linux") && Files.isDirectory(Path.of("/proc/self/task")));
    }

    @Test
    @DisplayName("M11 §3 · in HotSpot on Linux, Java priorities do not reach the OS by default")
    void defaultPolicyIgnoresPriorities() throws Exception {
        ChildJvm.Result result = ChildJvm.run(PriorityNiceProbe.class);

        assertThat(result.exitCode()).isZero();
        String processNice = result.lines().getFirst().substring("process nice=".length());
        assertThat(result.lines())
                .containsExactly(
                        "process nice=" + processNice,
                        "prio-min priority=1 nice=" + processNice,
                        "prio-max priority=10 nice=" + processNice);
    }

    @Test
    @DisplayName("M11 §3 · with -XX:ThreadPriorityPolicy=1, HotSpot on Linux maps MIN_PRIORITY to nice 4")
    void aggressivePolicyMapsToNice() throws Exception {
        ChildJvm.Result result = ChildJvm.run(PriorityNiceProbe.class, Map.of(), List.of("-XX:ThreadPriorityPolicy=1"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).contains("prio-min priority=1 nice=4");
    }
}
