package dev.interview.jvm.m10.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// kill -3 (SIGQUIT) against a deadlocked child: the dump goes to the child's own standard output, not to the caller.
class QuitSignalTest {

    @Test
    @DisplayName(
            "M10 §7 · kill -3 prints the dump and the deadlock report to the JVM's standard output, and the JVM keeps running")
    void sigquitPrintsToTheTargetsStdout(@TempDir Path workDir) throws Exception {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"), "SIGQUIT is a POSIX signal");
        try (var service = RunningJvm.start(
                DeadlockedService.class, List.of("-Xmx64m", "-D" + DeadlockedService.KIND + "=monitors"), workDir)) {
            Process kill = new ProcessBuilder("kill", "-3", String.valueOf(service.pid())).start();
            assertThat(kill.waitFor(10, TimeUnit.SECONDS)).isTrue();

            String output = awaitOutput(service, "Found 1 deadlock.");
            assertThat(output)
                    .contains("Full thread dump")
                    .contains("Found one Java-level deadlock:")
                    .contains("Heap");
            assertThat(service.isAlive()).isTrue();
        }
    }

    private static String awaitOutput(RunningJvm service, String marker) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        String output = String.join("\n", service.output());
        while (!output.contains(marker) && System.nanoTime() < deadline) {
            LockSupport.parkNanos(Duration.ofMillis(50).toNanos());
            output = String.join("\n", service.output());
        }
        return output;
    }
}
