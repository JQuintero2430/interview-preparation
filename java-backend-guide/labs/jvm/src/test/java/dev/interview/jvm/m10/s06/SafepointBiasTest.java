package dev.interview.jvm.m10.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// R4: why a sampler built on Thread.getAllStackTraces() sees threads only at safepoints. Each call is one
// "ThreadDump" safepoint in the child's log, so every stack it returns was taken at a safepoint poll.
class SafepointBiasTest {

    @Test
    @DisplayName("M10 §6 · Thread.getAllStackTraces stops every thread at a ThreadDump safepoint")
    void getAllStackTracesIsASafepointOperation() throws Exception {
        var child = ChildJvm.run(StackPollingProbe.class.getName(), List.of("-Xlog:safepoint"), List.of());

        long threadDumps = child.lines().stream()
                .filter(line -> line.contains("Safepoint \"ThreadDump\""))
                .count();
        assertThat(child.exitCode()).isZero();
        assertThat(threadDumps).isGreaterThanOrEqualTo(StackPollingProbe.POLLS);
    }
}
