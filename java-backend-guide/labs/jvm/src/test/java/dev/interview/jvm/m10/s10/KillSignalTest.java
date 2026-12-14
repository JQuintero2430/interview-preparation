package dev.interview.jvm.m10.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R4: what a JVM leaves behind when it is killed from outside. Process.destroyForcibly() sends SIGKILL on Unix, the
// signal the kernel's OOM killer sends; destroy() sends SIGTERM. The JDK reports death by signal n as 128 + n, as
// shells do. RunningJvm does not expose the exit code, so this test starts its child itself.
class KillSignalTest {

    private static final List<String> OPTION_VARIABLES =
            List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS");

    @BeforeAll
    static void unixOnly() {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"), "signals are a Unix mechanism");
    }

    @Test
    @DisplayName("M10 §10 · a JVM killed with SIGKILL exits with 137 and runs no shutdown hook")
    void sigkillLeavesNoTrace(@TempDir Path dir) throws Exception {
        Path output = dir.resolve("out.txt");
        Process child = startAndAwaitReady(output);

        child.destroyForcibly();

        assertThat(child.waitFor(20, TimeUnit.SECONDS)).isTrue();
        assertThat(child.exitValue()).isEqualTo(128 + 9);
        assertThat(Files.readAllLines(output)).containsExactly(RunningJvm.READY);
    }

    @Test
    @DisplayName("M10 §10 · a JVM stopped with SIGTERM runs its shutdown hooks and exits with 143")
    void sigtermRunsHooks(@TempDir Path dir) throws Exception {
        Path output = dir.resolve("out.txt");
        Process child = startAndAwaitReady(output);

        child.destroy();

        assertThat(child.waitFor(20, TimeUnit.SECONDS)).isTrue();
        assertThat(child.exitValue()).isEqualTo(128 + 15);
        assertThat(Files.readAllLines(output)).containsExactly(RunningJvm.READY, ShutdownHookProbe.HOOK_LINE);
    }

    private static Process startAndAwaitReady(Path output) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(List.of("-Xmx32m", "-cp", System.getProperty("java.class.path")));
        command.add(ShutdownHookProbe.class.getName());
        ProcessBuilder builder =
                new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().keySet().removeAll(OPTION_VARIABLES);
        Process child = builder.start();
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!Files.readAllLines(output).contains(RunningJvm.READY)) {
            if (System.nanoTime() > deadline || !child.isAlive()) {
                child.destroyForcibly();
                throw new AssertionError("child never got ready: " + Files.readAllLines(output));
            }
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        return child;
    }
}
