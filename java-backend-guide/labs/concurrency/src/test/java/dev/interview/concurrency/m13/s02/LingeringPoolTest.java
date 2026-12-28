package dev.interview.concurrency.m13.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.ChildJvm;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LingeringPoolTest {

    // The variables the container sets would make the child print "Picked up ..." (same list as ChildJvm).
    private static final List<String> ECHOED_OPTION_VARIABLES =
            List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS");

    @Test
    @DisplayName("M13 §2 · a child JVM with a live fixed pool does not exit until shutdown")
    void livePoolKeepsTheJvmAlive() throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        ProcessBuilder builder = new ProcessBuilder(
                        java.toString(),
                        "-cp",
                        System.getProperty("java.class.path"),
                        LingeringPoolProbe.class.getName(),
                        "forgotten")
                .redirectErrorStream(true);
        builder.environment().keySet().removeAll(ECHOED_OPTION_VARIABLES);
        Process child = builder.start();
        try {
            BufferedReader out =
                    new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8));
            List<String> lines = new ArrayList<>();
            lines.add(out.readLine());
            lines.add(out.readLine());
            assertThat(lines).containsExactly("task done on pool-1-thread-1", "main returned");

            // main has returned, yet the JVM is still running: two idle non-daemon workers keep it alive.
            assertThat(child.waitFor(1, TimeUnit.SECONDS)).isFalse(); // a bound, not a duration

            try (Writer in = new OutputStreamWriter(child.getOutputStream(), StandardCharsets.UTF_8)) {
                in.write("stop\n");
            }
            assertThat(child.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(child.exitValue()).isZero();
            assertThat(out.readLine()).isEqualTo("shutdown requested");
        } finally {
            child.destroyForcibly();
        }
    }

    @Test
    @DisplayName("M13 §2 · a pool of daemon threads lets the JVM exit and drops the work still running")
    void daemonPoolLosesWork() throws Exception {
        ChildJvm.Result result = ChildJvm.run(LingeringPoolProbe.class.getName(), List.of(), List.of("daemon-pool"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).containsExactly("task done", "main returned"); // never "second task finished"
    }
}
