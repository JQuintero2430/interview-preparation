package dev.interview.jvm.m08.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NativeCrashTest {

    @Test
    @DisplayName("M08 §8 · a native crash ends the JVM and writes an error report")
    void nativeCrash_endsJvm(@TempDir Path dir) throws Exception {
        Path errorFile = dir.resolve("hs_err.log");

        var result = ChildJvm.run(
                NativeCrashProbe.class.getName(),
                List.of(
                        "--enable-native-access=ALL-UNNAMED",
                        "-XX:ErrorFile=" + errorFile,
                        "-XX:-CreateCoredumpOnCrash"),
                List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines())
                .contains("reading address 0", "# A fatal error has been detected by the Java Runtime Environment:")
                .noneMatch(line -> line.startsWith("caught "))
                .doesNotContain("finally ran");
        assertThat(errorFile).exists();
        assertThat(Files.readString(errorFile)).contains("Problematic frame:");
    }
}
