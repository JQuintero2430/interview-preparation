package dev.interview.jvm.m10.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.ChildJvm;
import java.lang.management.ManagementFactory;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// R1 in a child JVM (SelfDiagnosis): ThreadMXBean deadlock detection, as a service would run it on itself.
class DeadlockDetectorTest {

    @Test
    @DisplayName("M10 §7 · ThreadMXBean finds a monitor deadlock and names the owner")
    void monitorDeadlockIsFound() throws Exception {
        var child = ChildJvm.run(SelfDiagnosis.class.getName(), List.of("-Xmx64m"), List.of("monitors"));

        assertThat(child.exitCode()).isZero();
        assertThat(child.lines())
                .contains(
                        "before=null",
                        "transfer-a-to-b BLOCKED waits-for=dev.interview.jvm.m10.s07.Account held-by=transfer-b-to-a",
                        "transfer-b-to-a BLOCKED waits-for=dev.interview.jvm.m10.s07.Account held-by=transfer-a-to-b",
                        "monitors-only=2");
    }

    @Test
    @DisplayName(
            "M10 §7 · findMonitorDeadlockedThreads misses a ReentrantLock deadlock that findDeadlockedThreads finds")
    void lockDeadlockNeedsFindDeadlockedThreads() throws Exception {
        var child = ChildJvm.run(SelfDiagnosis.class.getName(), List.of("-Xmx64m"), List.of("locks"));

        assertThat(child.exitCode()).isZero();
        String lock = "java.util.concurrent.locks.ReentrantLock$NonfairSync";
        assertThat(child.lines())
                .contains(
                        "ledger-1 WAITING waits-for=" + lock + " held-by=ledger-2",
                        "ledger-2 WAITING waits-for=" + lock + " held-by=ledger-1",
                        "monitors-only=0");
    }

    @Test
    @DisplayName("M10 §7 · DeadlockDetector reports nothing when no thread is deadlocked")
    void noDeadlockGivesAnEmptyList() {
        assertThat(new DeadlockDetector(ManagementFactory.getThreadMXBean()).find())
                .isEmpty();
    }
}
