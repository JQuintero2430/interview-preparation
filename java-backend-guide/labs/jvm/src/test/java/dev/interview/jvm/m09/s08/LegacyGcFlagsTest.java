package dev.interview.jvm.m09.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

// Java 8 GC logging and sizing flags on a JDK 25 JVM: three still start (a child JVM without -XX:ActiveProcessorCount
// runs G1 on a server-class machine), with a warning naming the -Xlog
// replacement; the rest stop the JVM before main runs.
class LegacyGcFlagsTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(
            delimiter = '|',
            value = {
                "-XX:+PrintGC         | -XX:+PrintGC is deprecated. Will use -Xlog:gc instead.",
                "-XX:+PrintGCDetails  | -XX:+PrintGCDetails is deprecated. Will use -Xlog:gc* instead."
            })
    @DisplayName("M09 §8 · PrintGC and PrintGCDetails still start, with a warning naming the -Xlog form")
    void deprecatedFlags_startWithAWarning(String flag, String warning) throws Exception {
        var result = ChildJvm.run(PrintedFlags.NoOpMain.class.getName(), List.of(flag), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).anySatisfy(line -> assertThat(line).endsWith("[warning][gc] " + warning));
    }

    @Test
    @DisplayName("M09 §8 · -Xloggc still starts, warns, and writes the gc log to the named file")
    void xloggc_isMappedToXlogFileOutput(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("gc.log");
        var result = ChildJvm.run(PrintedFlags.NoOpMain.class.getName(), List.of("-Xloggc:" + log), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .anySatisfy(line -> assertThat(line)
                        .endsWith("[warning][gc] -Xloggc is deprecated. Will use -Xlog:gc:" + log + " instead."));
        assertThat(Files.readAllLines(log)).anySatisfy(line -> assertThat(line).endsWith("Using G1"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "-XX:+PrintGCDateStamps",
                "-XX:+PrintTenuringDistribution",
                "-XX:+UseGCLogFileRotation",
                "-XX:MaxRAMFraction=2",
                "-XX:+UseCGroupMemoryLimitForHeap"
            })
    @DisplayName("M09 §8 · other Java 8 GC flags are unrecognized and the JVM does not start")
    void removedFlags_stopTheJvm(String flag) throws Exception {
        var result = ChildJvm.run(PrintedFlags.NoOpMain.class.getName(), List.of(flag), List.of());
        String name = flag.substring("-XX:".length()).replaceFirst("^[+-]", "");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.lines()).contains("Unrecognized VM option '" + name + "'");
    }
}
