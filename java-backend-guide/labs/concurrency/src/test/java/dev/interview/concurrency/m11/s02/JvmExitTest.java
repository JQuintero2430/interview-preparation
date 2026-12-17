package dev.interview.concurrency.m11.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.support.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JvmExitTest {

    @Test
    @DisplayName("M11 §2 · the JVM exits when only daemon threads remain")
    void daemonsDoNotKeepJvmAlive() throws Exception {
        ChildJvm.Result result = ChildJvm.run(DaemonOnlyProbe.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).containsExactly("heartbeat-0 daemon=true alive=true", "main returns");
    }

    @Test
    @DisplayName("M11 §2 · a running non-daemon thread keeps the JVM alive after main returns")
    void userThreadKeepsJvmAlive() throws Exception {
        ChildJvm.Result result = ChildJvm.run(UserThreadProbe.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).containsExactly("main returns", "exporter: main alive=false", "exporter ends");
    }

    @Test
    @DisplayName("M11 §2 · an uncaught exception prints \"Exception in thread\" and kills only that thread")
    void uncaughtExceptionKillsOnlyItsThread() throws Exception {
        ChildJvm.Result result = ChildJvm.run(UncaughtProbe.class);
        List<String> lines = result.lines();

        assertThat(result.exitCode()).isZero();
        assertThat(lines.getFirst())
                .isEqualTo("Exception in thread \"importer\" java.lang.IllegalStateException: bad row 42");
        assertThat(lines.get(1)).startsWith("\tat ");
        assertThat(lines.subList(lines.size() - 2, lines.size()))
                .containsExactly("importer alive=false", "main still running");
    }
}
