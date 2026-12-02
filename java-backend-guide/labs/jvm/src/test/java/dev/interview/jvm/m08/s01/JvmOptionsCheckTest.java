package dev.interview.jvm.m08.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m08.s01.JvmOptionsCheck.Finding;
import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JvmOptionsCheckTest {

    @Test
    @DisplayName("M08 §1 · the check flags PermSize and MaxPermSize with the Metaspace flags that superseded them")
    void permGenOptions_areFlagged() {
        List<Finding> findings =
                JvmOptionsCheck.check(List.of("-Xmx1g", "-XX:PermSize=64m", "-XX:MaxPermSize=256m", "-Xss512k"));

        assertThat(findings)
                .containsExactly(
                        new Finding("-XX:PermSize=64m", "-XX:MetaspaceSize="),
                        new Finding("-XX:MaxPermSize=256m", "-XX:MaxMetaspaceSize="));
    }

    @Test
    @DisplayName("M08 §1 · a JDK 25 JVM starts with the Metaspace flags")
    void metaspaceOptions_start() throws Exception {
        var result = ChildJvm.run(
                PrintedFlags.NoOpMain.class.getName(),
                List.of("-XX:MetaspaceSize=64m", "-XX:MaxMetaspaceSize=256m"),
                List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).isEmpty();
    }
}
