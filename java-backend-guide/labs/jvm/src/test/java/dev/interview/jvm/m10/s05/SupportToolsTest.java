package dev.interview.jvm.m10.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SupportToolsTest {

    @Test
    @DisplayName("M10 §5 · RunningJvm returns once the child is ready, and close() ends the child")
    void runningJvmLifecycle(@TempDir Path workDir) throws Exception {
        RunningJvm child = RunningJvm.start(DiagnosticTarget.class, List.of("-Xmx64m"), workDir);
        try (child) {
            assertThat(child.isAlive()).isTrue();
            assertThat(child.pid()).isNotEqualTo(ProcessHandle.current().pid());
            assertThat(child.output()).contains(RunningJvm.READY);
        }
        assertThat(child.isAlive()).isFalse();
    }

    @Test
    @DisplayName("M10 §5 · JdkTool runs a JDK tool without the container's option variables")
    void jdkToolStripsOptionVariables() throws Exception {
        var result = JdkTool.run("jcmd", "-h");

        assertThat(result.exitCode()).isZero();
        assertThat(result.text()).contains("Usage: jcmd").doesNotContain("Picked up");
    }

    @Test
    @DisplayName("M10 §5 · JdkTool reports a tool's non-zero exit code")
    void jdkToolReportsFailure() throws Exception {
        var result = JdkTool.run("jstat", "-no-such-option");

        assertThat(result.exitCode()).isNotZero();
    }
}
