package dev.interview.jvm.m09.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GcRootsTest {

    @Test
    @DisplayName("M09 §1 · a G1 young pause scans thread stacks, class loader data, VM and JNI global handles as roots")
    void g1YoungPause_logsOneTimerPerRootKind(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("gc.log");
        List<String> options = List.of("-XX:+UseG1GC", "-Xms64m", "-Xmx64m", "-Xlog:gc+phases=trace:file=" + log);

        var result = ChildJvm.run(AllocationChurn.class.getName(), options, List.of());

        assertThat(result.exitCode()).isZero();
        String text = Files.readString(log);
        assertThat(text)
                .contains("Ext Root Scanning (ms):")
                .contains("Thread Roots (ms):")
                .contains("CLDG Roots (ms):")
                .contains("VM Global Roots (ms):")
                .contains("JNI Global Roots (ms):")
                .contains("Code Root Scan (ms):");
    }
}
