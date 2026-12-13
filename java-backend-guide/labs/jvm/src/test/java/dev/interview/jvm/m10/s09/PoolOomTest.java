package dev.interview.jvm.m10.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// R4: a real "Java heap space" error in pool threads of a child JVM with a 32 MB heap.
class PoolOomTest {

    private static final String HEAP_ERROR = "java.lang.OutOfMemoryError: Java heap space";

    @Test
    @DisplayName("M10 §9 · an OutOfMemoryError in a pool thread fails that task, and the JVM keeps running")
    void poolTaskFailsJvmContinues() throws Exception {
        var result = run("submit");

        assertThat(result.lines()).containsExactly("report failed with: " + HEAP_ERROR, "next task: ok");
        assertThat(result.exitCode()).isZero();
    }

    @Test
    @DisplayName("M10 §9 · a periodic job that hits an OutOfMemoryError stops for good, and the JVM prints nothing")
    void periodicJobStopsSilently() throws Exception {
        var result = run("scheduled");

        assertThat(result.lines()).containsExactly("job failed with: " + HEAP_ERROR, "job done: true", "runs: 3");
        assertThat(result.exitCode()).isZero();
    }

    @Test
    @DisplayName("M10 §9 · ExitOnOutOfMemoryError ends the JVM even when a Future would have swallowed the error")
    void exitFlagBeatsTheFuture() throws Exception {
        var result = run("scheduled", "-XX:+ExitOnOutOfMemoryError");

        assertThat(result.lines()).containsExactly("Terminating due to " + HEAP_ERROR);
        assertThat(result.exitCode()).isEqualTo(3);
    }

    private static ChildJvm.Result run(String mode, String... flags) throws Exception {
        List<String> options = new java.util.ArrayList<>(List.of("-Xmx32m"));
        options.addAll(List.of(flags));
        return ChildJvm.run(PoolOomProbe.class.getName(), options, List.of(mode));
    }
}
