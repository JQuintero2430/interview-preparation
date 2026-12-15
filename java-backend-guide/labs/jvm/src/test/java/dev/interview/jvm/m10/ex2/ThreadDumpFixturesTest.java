package dev.interview.jvm.m10.ex2;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Exercise 10.2 edge cases as small text fixtures, in the layout HotSpot prints (a tab before "at" and "- " lines).
// Real dumps never contain these cases on demand: a line from another format, a JDK 17 hexadecimal nid, a three-thread
// cycle with a fourth thread queued behind it, a thread that moved between dumps.
class ThreadDumpFixturesTest {

    @Test
    @DisplayName("Ex10.2 · (1) an unknown line is counted and skipped, and the threads around it are still read")
    void countsUnknownLines() {
        var report = ThreadDumpReport.parse("""
                "worker-1" #21 [2001] prio=5 os_prio=0 cpu=1.00ms elapsed=2.00s tid=0x00007f0000000001 nid=2001 runnable  [0x00007f0000001000]
                   java.lang.Thread.State: RUNNABLE
                \tat com.acme.Worker.run(Worker.java:10)
                this line belongs to no dump format
                \tat java.lang.Thread.run(java.base@25/Thread.java:1474)

                "worker-2" #22 [2002] prio=5 os_prio=0 cpu=1.00ms elapsed=2.00s tid=0x00007f0000000002 nid=2002 runnable  [0x00007f0000002000]
                   java.lang.Thread.State: RUNNABLE
                \tat com.acme.Worker.run(Worker.java:12)
                """.lines());

        assertThat(report.unknownLines()).isEqualTo(1);
        assertThat(report.threads()).extracting(ThreadEntry::name).containsExactly("worker-1", "worker-2");
        assertThat(report.thread("worker-1").orElseThrow().frames())
                .extracting(Frame::method)
                .containsExactly("com.acme.Worker.run", "java.lang.Thread.run");
    }

    @Test
    @DisplayName("Ex10.2 · (1) a JDK 17 header, with a hexadecimal nid and no OS id in brackets, is read")
    void readsAHexadecimalNid() {
        var report = ThreadDumpReport.parse("""
                "main" #1 prio=5 os_prio=0 cpu=12.00ms elapsed=3.00s tid=0x00007f0c4c028000 nid=0x1a2b waiting on condition  [0x00007f0c53ffe000]
                   java.lang.Thread.State: TIMED_WAITING (sleeping)
                \tat java.lang.Thread.sleep(java.base@17/Native Method)
                "VM Thread" os_prio=0 cpu=2.00ms elapsed=3.10s tid=0x00007f0c4c0f5000 nid=0x1a30 runnable
                """.lines());

        var main = report.thread("main").orElseThrow();
        assertThat(main.nid()).isEqualTo(0x1a2b);
        assertThat(main.javaId()).hasValue(1);
        assertThat(main.state()).contains(Thread.State.TIMED_WAITING);
        assertThat(report.thread("VM Thread").orElseThrow().nid()).isEqualTo(0x1a30);
        assertThat(report.unknownLines()).isZero();
    }

    @Test
    @DisplayName("Ex10.2 · (4) a three-thread cycle is found without the JVM's report; a thread queued behind it is"
            + " not part of it")
    void findsALongerCycleAndLeavesTheQueueOut() {
        var report = ThreadDumpReport.parse("""
                "a" #31 [3001] prio=5 os_prio=0 cpu=1.00ms elapsed=9.00s tid=0x1 nid=3001 waiting for monitor entry  [0x1000]
                   java.lang.Thread.State: BLOCKED (on object monitor)
                \tat com.acme.Step.run(Step.java:1)
                \t- waiting to lock <0x00000000000000b0> (a com.acme.B)
                \t- locked <0x00000000000000a0> (a com.acme.A)
                "b" #32 [3002] prio=5 os_prio=0 cpu=1.00ms elapsed=9.00s tid=0x2 nid=3002 waiting for monitor entry  [0x2000]
                   java.lang.Thread.State: BLOCKED (on object monitor)
                \tat com.acme.Step.run(Step.java:1)
                \t- waiting to lock <0x00000000000000c0> (a com.acme.C)
                \t- locked <0x00000000000000b0> (a com.acme.B)
                "c" #33 [3003] prio=5 os_prio=0 cpu=1.00ms elapsed=9.00s tid=0x3 nid=3003 waiting for monitor entry  [0x3000]
                   java.lang.Thread.State: BLOCKED (on object monitor)
                \tat com.acme.Step.run(Step.java:1)
                \t- waiting to lock <0x00000000000000a0> (a com.acme.A)
                \t- locked <0x00000000000000c0> (a com.acme.C)
                "queued" #34 [3004] prio=5 os_prio=0 cpu=1.00ms elapsed=9.00s tid=0x4 nid=3004 waiting for monitor entry  [0x4000]
                   java.lang.Thread.State: BLOCKED (on object monitor)
                \tat com.acme.Step.run(Step.java:1)
                \t- waiting to lock <0x00000000000000a0> (a com.acme.A)
                """.lines());

        assertThat(report.deadlocks()).containsExactly(Set.of("a", "b", "c"));
        assertThat(report.reportedDeadlocks()).isEmpty();
        assertThat(report.contention().getFirst().waiters()).containsExactlyInAnyOrder("c", "queued");
    }

    @Test
    @DisplayName("Ex10.2 · (6) a thread that moved to another method, or is missing from one dump, is not stuck;"
            + " fewer than two dumps is an error")
    void leavesMovingAndMissingThreadsOut() {
        var first = ThreadDumpReport.parse("""
                "mover" #41 [4001] prio=5 os_prio=0 cpu=5.00ms elapsed=1.00s tid=0x1 nid=4001 runnable  [0x1000]
                   java.lang.Thread.State: RUNNABLE
                \tat com.acme.Import.parse(Import.java:20)
                "waiter" #42 [4002] prio=5 os_prio=0 cpu=1.00ms elapsed=1.00s tid=0x2 nid=4002 waiting on condition  [0x2000]
                   java.lang.Thread.State: WAITING (parking)
                \tat jdk.internal.misc.Unsafe.park(java.base@25/Native Method)
                """.lines());
        var second = ThreadDumpReport.parse("""
                "mover" #41 [4001] prio=5 os_prio=0 cpu=9.00ms elapsed=6.00s tid=0x1 nid=4001 runnable  [0x1000]
                   java.lang.Thread.State: RUNNABLE
                \tat com.acme.Import.store(Import.java:40)
                "waiter" #42 [4002] prio=5 os_prio=0 cpu=1.00ms elapsed=6.00s tid=0x2 nid=4002 waiting on condition  [0x2000]
                   java.lang.Thread.State: WAITING (parking)
                \tat jdk.internal.misc.Unsafe.park(java.base@25/Native Method)
                "late" #43 [4003] prio=5 os_prio=0 cpu=0.10ms elapsed=0.50s tid=0x3 nid=4003 waiting on condition  [0x3000]
                   java.lang.Thread.State: WAITING (parking)
                \tat jdk.internal.misc.Unsafe.park(java.base@25/Native Method)
                """.lines());

        assertThat(ThreadDumpReport.stuck(List.of(first, second)))
                .singleElement()
                .satisfies(waiter -> {
                    assertThat(waiter.name()).isEqualTo("waiter");
                    assertThat(waiter.cpuGrowthMillis()).hasValue(0.0);
                });
        assertThatThrownBy(() -> ThreadDumpReport.stuck(List.of(first))).isInstanceOf(IllegalArgumentException.class);
    }
}
