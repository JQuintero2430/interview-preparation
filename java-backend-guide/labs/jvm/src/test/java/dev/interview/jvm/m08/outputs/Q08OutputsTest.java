package dev.interview.jvm.m08.outputs;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Question-bank claims of M08 (QB-M08-01 onwards). Every check runs in a child JVM, because each one depends on
// options fixed when a JVM starts (an agent, header layout, heap size, native memory tracking).
class Q08OutputsTest {

    private static final String NO_OP_MAIN = PrintedFlags.NoOpMain.class.getName();

    @TempDir
    Path directory;

    @Test
    @DisplayName(
            "Q08.06 · new Object() 16, Long 24, int[3] 32, TwoInts 24 by default; 8, 16, 24, 16 with compact headers")
    void q08_06() throws Exception {
        Path agent = agentJar(Q08_06.class);

        assertThat(sizes(agent, List.of()))
                .containsExactly("new Object(): 16", "Long: 24", "int[3]: 32", "TwoInts: 24");
        assertThat(sizes(agent, List.of("-XX:+UseCompactObjectHeaders")))
                .containsExactly("new Object(): 8", "Long: 16", "int[3]: 24", "TwoInts: 16");
    }

    @Test
    @DisplayName("Q08.04 · Native Memory Tracking's summary lists the JVM's native areas next to the Java heap")
    void q08_04_nativeMemoryTrackingCategories() throws Exception {
        ChildJvm.Result result = ChildJvm.run(
                NO_OP_MAIN,
                List.of(
                        "-XX:NativeMemoryTracking=summary",
                        "-XX:+UnlockDiagnosticVMOptions",
                        "-XX:+PrintNMTStatistics"),
                List.of());

        assertThat(result.exitCode()).isZero();
        List<String> categories = result.lines().stream()
                .filter(line -> line.matches("^-\\s+.+\\(reserved=.*"))
                .map(line -> line.replaceFirst("^-\\s+", "").replaceFirst("\\s*\\(reserved=.*", ""))
                .toList();
        assertThat(categories)
                .contains("Java Heap", "Class", "Metaspace", "Thread", "Code", "GC", "Compiler", "Symbol", "Internal");
    }

    @Test
    @DisplayName("Q08.05 · JDK 25 does not recognize -XX:+UseBiasedLocking and refuses to start")
    void q08_05_biasedLockingIsGone() throws Exception {
        ChildJvm.Result result = ChildJvm.run(NO_OP_MAIN, List.of("-XX:+UseBiasedLocking"), List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines()).contains("Unrecognized VM option 'UseBiasedLocking'");
    }

    @Test
    @DisplayName("Q08.07 · compressed oops mode by heap size: 32-bit at 1g, zero based at 8g, non-zero base at 31g,"
            + " none at 32g")
    void q08_07_compressedOopsModeFollowsHeapSize() throws Exception {
        assertThat(coopsMode("1g")).hasValueSatisfying(mode -> assertThat(mode).startsWith("32-bit"));
        assertThat(coopsMode("8g")).hasValueSatisfying(mode -> assertThat(mode).startsWith("Zero based"));
        assertThat(coopsMode("31g")).hasValueSatisfying(mode -> assertThat(mode).startsWith("Non-zero"));
        assertThat(coopsMode("32g")).isEmpty();
    }

    // The mode HotSpot logs at start-up, for example "Zero based, Oop shift amount: 3"; empty when compressed oops
    // are off, because nothing is logged then.
    private static Optional<String> coopsMode(String maxHeap) throws IOException, InterruptedException {
        ChildJvm.Result result =
                ChildJvm.run(NO_OP_MAIN, List.of("-Xmx" + maxHeap, "-Xlog:gc+heap+coops=debug"), List.of());
        assertThat(result.exitCode()).isZero();
        String marker = "Compressed Oops mode: ";
        return result.lines().stream()
                .filter(line -> line.contains(marker))
                .map(line -> line.substring(line.indexOf(marker) + marker.length()))
                .findFirst();
    }

    private List<String> sizes(Path agent, List<String> options) throws IOException, InterruptedException {
        List<String> jvmOptions = Stream.concat(options.stream(), Stream.of("-javaagent:" + agent))
                .toList();
        ChildJvm.Result result = ChildJvm.run(Q08_06.class.getName(), jvmOptions, List.of());
        assertThat(result.exitCode()).as("output: %s", result.lines()).isZero();
        return result.lines();
    }

    // A manifest-only agent jar: the agent class itself is found on the child's class path.
    private Path agentJar(Class<?> agentClass) throws IOException {
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.put(new Attributes.Name("Premain-Class"), agentClass.getName());
        Path jar = directory.resolve("q08-agent.jar");
        try (OutputStream file = Files.newOutputStream(jar);
                JarOutputStream ignored = new JarOutputStream(file, manifest)) {
            // The manifest is the whole jar.
        }
        return jar;
    }
}
