package dev.interview.jvm.m10.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// R4: each kind of OutOfMemoryError provoked in its own child JVM with small limits, and the message it ends with.
class OomMessagesTest {

    private static final String ERROR = "Exception in thread \"main\" java.lang.OutOfMemoryError: ";

    static Stream<Arguments> kinds() {
        return Stream.of(
                Arguments.of("big-request", List.of("-Xmx16m"), "Java heap space", OomKind.JAVA_HEAP),
                Arguments.of("array", List.of("-Xmx16m"), "Requested array size exceeds VM limit", OomKind.ARRAY_SIZE),
                Arguments.of("metaspace", List.of("-XX:MaxMetaspaceSize=16m"), "Metaspace", OomKind.METASPACE),
                Arguments.of(
                        "metaspace",
                        List.of("-XX:CompressedClassSpaceSize=16m"),
                        "Compressed class space",
                        OomKind.COMPRESSED_CLASS_SPACE),
                Arguments.of(
                        "direct",
                        List.of("-XX:MaxDirectMemorySize=1m"),
                        "Cannot reserve 262144 bytes of direct buffer memory (allocated: 1048576, limit: 1048576)",
                        OomKind.DIRECT_BUFFER),
                Arguments.of(
                        "thread",
                        List.of(),
                        "unable to create native thread: possibly out of memory or process/resource limits reached",
                        OomKind.NATIVE_THREAD));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("kinds")
    @DisplayName("M10 §9 · each OutOfMemoryError message names the exhausted area")
    void messageNamesTheArea(String mode, List<String> options, String message, OomKind kind) throws Exception {
        var result = probe(mode, options);

        assertThat(result.lines()).contains(ERROR + message);
        assertThat(OomKind.of(message)).isEqualTo(kind);
        assertThat(result.exitCode()).isEqualTo(1);
    }

    @Test
    @DisplayName("M10 §9 · a thread that cannot be started is reported by the JVM before the error, with the OS reason")
    void nativeThreadFailureIsLogged() throws Exception {
        var result = probe("thread", List.of());

        assertThat(result.lines())
                .anyMatch(line -> line.contains("[warning][os,thread] Failed to start thread")
                        && line.contains("pthread_create failed"))
                .anyMatch(line ->
                        line.contains("[warning][os,thread] Failed to start the native thread for java.lang.Thread"
                                + " \"huge-stack\""));
    }

    @Test
    @DisplayName(
            "M10 §9 · an array longer than the VM limit fails whatever the heap; one just under it fails as heap space")
    void arrayLimitIsNotAHeapLimit() throws Exception {
        assertThat(probe("array", List.of("-Xmx1g")).lines()).contains(ERROR + "Requested array size exceeds VM limit");
        assertThat(probe("array-soft-max", List.of("-Xmx16m")).lines()).contains(ERROR + "Java heap space");
    }

    @Test
    @DisplayName("M10 §9 · without MaxDirectMemorySize the direct-buffer limit equals the maximum heap size")
    void directLimitDefaultsToMaxHeap() throws Exception {
        var result = probe("direct", List.of("-Xmx32m"));

        String maxMemory = result.lines().getFirst().substring("maxMemory=".length());
        assertThat(result.lines())
                .anyMatch(line ->
                        line.startsWith(ERROR + "Cannot reserve ") && line.endsWith("limit: " + maxMemory + ")"));
    }

    @Test
    @DisplayName("M10 §9 · when the heap is full, the uncaught-exception report itself can fail")
    void fullHeapCanSwallowTheReport() throws Exception {
        var result = probe("heap", List.of("-Xmx16m"));

        assertThat(result.lines())
                .contains("Exception: java.lang.OutOfMemoryError thrown from the UncaughtExceptionHandler in thread"
                        + " \"main\"")
                .noneMatch(line -> line.contains("Java heap space"));
        assertThat(result.exitCode()).isEqualTo(1);
    }

    static ChildJvm.Result probe(String mode, List<String> options) throws Exception {
        return ChildJvm.run(OomProbe.class.getName(), options, List.of(mode));
    }
}
