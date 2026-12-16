package dev.interview.concurrency.m11.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.support.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class ThreadMemoryTest {

    @RepeatedTest(20)
    @DisplayName("M11 §1 · threads share heap objects and have their own locals")
    void sharedHeapPrivateLocals() throws InterruptedException {
        int[] results = SharedAndPrivate.countInWorkers(4, 100_000);

        assertThat(results).containsExactly(100_000, 100_000, 100_000, 100_000);
    }

    @Test
    @DisplayName("M11 §1 · a JVM running only main already has JVM-created daemon threads")
    void jvmStartsItsOwnThreads() throws Exception {
        ChildJvm.Result result = ChildJvm.run(JvmThreadsProbe.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .contains(
                        "main daemon=false",
                        "Reference Handler daemon=true",
                        "Finalizer daemon=true",
                        "Signal Dispatcher daemon=true");
        List<String> others = result.lines().stream()
                .filter(line -> !line.startsWith("main "))
                .toList();
        assertThat(others).isNotEmpty().allMatch(line -> line.endsWith("daemon=true"));
    }
}
