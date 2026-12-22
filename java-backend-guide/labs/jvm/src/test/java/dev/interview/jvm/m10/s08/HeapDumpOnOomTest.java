package dev.interview.jvm.m10.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.testsupport.ChildJvm;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R4: -XX:+HeapDumpOnOutOfMemoryError in a child that exhausts a 32 MB heap, with a file path, a directory path and a
// path whose directory does not exist.
class HeapDumpOnOomTest {

    @Test
    @DisplayName("M10 §8 · HeapDumpOnOutOfMemoryError writes a dump at the configured path")
    void dumpAtConfiguredFile(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("oom.hprof");

        var result = fill(List.of("-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=" + file));

        assertThat(result.lines())
                .contains("java.lang.OutOfMemoryError: Java heap space", "Dumping heap to " + file + " ...")
                .anyMatch(line -> line.startsWith("Heap dump file created ["));
        assertThat(header(file)).isEqualTo("JAVA PROFILE 1.0.2");
        assertThat(result.exitCode()).isEqualTo(1); // the error still reaches main, which dies of it
    }

    @Test
    @DisplayName("M10 §8 · the JVM creates the dump readable and writable by its own user only")
    void dumpIsOwnerOnly(@TempDir Path dir) throws Exception {
        assumeTrue(Files.getFileAttributeView(dir, PosixFileAttributeView.class) != null, "POSIX file system");
        Path file = dir.resolve("oom.hprof");

        fill(List.of("-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=" + file));

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
                .isEqualTo("rw-------");
    }

    @Test
    @DisplayName("M10 §8 · a directory as HeapDumpPath gets java_pid<pid>.hprof inside it")
    void directoryGetsDefaultName(@TempDir Path dir) throws Exception {
        fill(List.of("-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=" + dir));

        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files.map(p -> p.getFileName().toString()))
                    .singleElement()
                    .asString()
                    .matches("java_pid\\d+\\.hprof");
        }
    }

    @Test
    @DisplayName(
            "M10 §8 · a HeapDumpPath in a missing directory loses the dump, and the JVM says so only in its output")
    void missingDirectoryLosesTheDump(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("missing").resolve("oom.hprof");

        var result = fill(List.of("-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=" + file));

        assertThat(result.lines()).anyMatch(line -> line.startsWith("Unable to create " + file + ": "));
        assertThat(file).doesNotExist();
        assertThat(result.exitCode()).isEqualTo(1);
    }

    @Test
    @DisplayName("M10 §8 · a fixed HeapDumpPath that already exists is not overwritten: the new dump is lost")
    void existingFileIsNotOverwritten(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("oom.hprof");
        Files.writeString(file, "dump of the previous crash");

        var result = fill(List.of("-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=" + file));

        assertThat(result.lines()).contains("Unable to create " + file + ": File exists");
        assertThat(Files.readString(file)).isEqualTo("dump of the previous crash");
    }

    @Test
    @DisplayName("M10 §8 · HeapDumpGzipLevel compresses the dump on OOM")
    void gzipLevelCompresses(@TempDir Path dir) throws Exception {
        fill(List.of("-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpGzipLevel=1", "-XX:HeapDumpPath=" + dir));

        try (Stream<Path> files = Files.list(dir)) {
            Path dump = files.findFirst().orElseThrow();
            assertThat(dump.getFileName().toString()).matches("java_pid\\d+\\.hprof\\.gz");
            try (InputStream in = Files.newInputStream(dump)) {
                assertThat(in.readNBytes(2)).containsExactly(0x1f, 0x8b); // gzip magic
            }
        }
    }

    private static ChildJvm.Result fill(List<String> dumpOptions) throws IOException, InterruptedException {
        var options = Stream.concat(Stream.of("-Xmx32m", "-XX:+UseSerialGC"), dumpOptions.stream())
                .toList();
        return ChildJvm.run(HeapFiller.class.getName(), options, List.of());
    }

    private static String header(Path dump) throws IOException {
        try (InputStream in = Files.newInputStream(dump)) {
            return new String(in.readNBytes(18), StandardCharsets.US_ASCII);
        }
    }
}
