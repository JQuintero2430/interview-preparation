package dev.interview.jvm.m10.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.jvm.support.ChildJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// R4: the OutOfMemoryError flags (-XX:+ExitOnOutOfMemoryError, -XX:+CrashOnOutOfMemoryError,
// -XX:+HeapDumpOnOutOfMemoryError, -XX:OnOutOfMemoryError) and which kinds of error they act on.
class OomFlagsTest {

    private static final List<String> LIMITS =
            List.of("-Xmx16m", "-XX:MaxMetaspaceSize=16m", "-XX:MaxDirectMemorySize=1m");

    @Test
    @DisplayName("M10 §9 · ExitOnOutOfMemoryError ends the JVM at the first OOM with exit code 3")
    void exitOnOutOfMemory() throws Exception {
        var result = probe("heap", "-XX:+ExitOnOutOfMemoryError");

        assertThat(result.lines()).contains("Terminating due to java.lang.OutOfMemoryError: Java heap space");
        assertThat(result.exitCode()).isEqualTo(3);
    }

    static Stream<Arguments> kinds() {
        return Stream.of(
                Arguments.of("heap", OomKind.JAVA_HEAP),
                Arguments.of("array", OomKind.ARRAY_SIZE),
                Arguments.of("metaspace", OomKind.METASPACE),
                Arguments.of("direct", OomKind.DIRECT_BUFFER),
                Arguments.of("thread", OomKind.NATIVE_THREAD));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    @DisplayName("M10 §9 · ExitOnOutOfMemoryError acts on heap, array-size and Metaspace errors, not on direct-buffer"
            + " or native-thread errors")
    void exitFlagCoversOnlyJvmReportedKinds(String mode, OomKind kind) throws Exception {
        var result = probe(mode, "-XX:+ExitOnOutOfMemoryError");

        boolean terminated = result.lines().stream().anyMatch(line -> line.startsWith("Terminating due to"));
        assertThat(terminated).isEqualTo(kind.jvmHookFires());
        assertThat(result.exitCode()).isEqualTo(kind.jvmHookFires() ? 3 : 1);
    }

    @Test
    @DisplayName("M10 §9 · HeapDumpOnOutOfMemoryError also dumps on a Metaspace error, not on a direct-buffer error")
    void heapDumpCoversMetaspaceNotDirect(@TempDir Path dir) throws Exception {
        Path metaspace = Files.createDirectory(dir.resolve("metaspace"));
        Path direct = Files.createDirectory(dir.resolve("direct"));

        probe("metaspace", "-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=" + metaspace);
        probe("direct", "-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=" + direct);

        try (Stream<Path> files = Files.list(metaspace)) {
            assertThat(files)
                    .singleElement()
                    .satisfies(file -> assertThat(file.toString()).endsWith(".hprof"));
        }
        try (Stream<Path> files = Files.list(direct)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    @DisplayName("M10 §9 · CrashOnOutOfMemoryError aborts the JVM and writes a fatal error log with the command line")
    void crashOnOutOfMemory(@TempDir Path dir) throws Exception {
        var result = probe(
                "big-request",
                "-Dm10.db.password=not-a-real-secret",
                "-XX:+CrashOnOutOfMemoryError",
                "-XX:-CreateCoredumpOnCrash",
                "-XX:ErrorFile=" + dir.resolve("hs_err_%p.log"));

        assertThat(result.lines())
                .contains("Aborting due to java.lang.OutOfMemoryError: Java heap space")
                .anyMatch(line -> line.contains("fatal error: OutOfMemory encountered: Java heap space"));
        assertThat(result.exitCode()).isNotZero();
        try (Stream<Path> files = Files.list(dir)) {
            List<Path> logs = files.toList();
            assertThat(logs).hasSize(1);
            Path log = logs.getFirst();
            assertThat(log.getFileName().toString()).matches("hs_err_\\d+\\.log");
            // the whole command line is copied into the log, system properties included
            assertThat(Files.readString(log)).contains("-Dm10.db.password=not-a-real-secret");
        }
    }

    @Test
    @DisplayName("M10 §9 · OnOutOfMemoryError runs its command once, with %p replaced by the process id")
    void onOutOfMemoryRunsTheCommand(@TempDir Path dir) throws Exception {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "POSIX shell");

        var result = probe("heap", "-XX:OnOutOfMemoryError=touch " + dir.resolve("oom-%p.flag"));

        assertThat(result.lines()).anyMatch(line -> line.startsWith("#   Executing /bin/sh -c \"touch "));
        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files.map(file -> file.getFileName().toString()))
                    .singleElement()
                    .asString()
                    .matches("oom-\\d+\\.flag");
        }
    }

    private static ChildJvm.Result probe(String mode, String... flags) throws Exception {
        List<String> options = Stream.concat(LIMITS.stream(), Stream.of(flags)).toList();
        return ChildJvm.run(OomProbe.class.getName(), options, List.of(mode));
    }
}
