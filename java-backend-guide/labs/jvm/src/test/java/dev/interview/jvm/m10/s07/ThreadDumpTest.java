package dev.interview.jvm.m10.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R6: jcmd Thread.print and Thread.dump_to_file against a child JVM that holds a real deadlock (DeadlockedService).
class ThreadDumpTest {

    private static final String ACCOUNT = "(a dev.interview.jvm.m10.s07.Account)";

    @Test
    @DisplayName("M10 §7 · a thread dump reports a Java-level deadlock with both threads and their locks")
    void monitorDeadlockIsReported(@TempDir Path workDir) throws Exception {
        try (var service = start("monitors", workDir)) {
            var dump = JdkTool.jcmd(service.pid(), "Thread.print");

            var aToB = DumpEntries.entry(dump.lines(), Deadlocks.TRANSFER_A_TO_B);
            var bToA = DumpEntries.entry(dump.lines(), Deadlocks.TRANSFER_B_TO_A);
            assertThat(DumpEntries.state(aToB)).isEqualTo("BLOCKED (on object monitor)");
            assertThat(DumpEntries.state(bToA)).isEqualTo("BLOCKED (on object monitor)");
            // each one waits for the monitor the other one holds
            assertThat(DumpEntries.lockAddress(aToB, "waiting to lock"))
                    .isEqualTo(DumpEntries.lockAddress(bToA, "locked"));
            assertThat(DumpEntries.lockAddress(bToA, "waiting to lock"))
                    .isEqualTo(DumpEntries.lockAddress(aToB, "locked"));
            assertThat(String.join("\n", aToB)).contains(ACCOUNT);
            assertThat(dump.text())
                    .contains("Found one Java-level deadlock:")
                    .contains("\"" + Deadlocks.TRANSFER_A_TO_B + "\":\n  waiting to lock monitor")
                    .contains("which is held by \"" + Deadlocks.TRANSFER_B_TO_A + "\"")
                    .contains("Found 1 deadlock.");
        }
    }

    @Test
    @DisplayName("M10 §7 · a deadlock on ReentrantLocks is reported with ownable synchronizers")
    void reentrantLockDeadlockIsReported(@TempDir Path workDir) throws Exception {
        try (var service = start("locks", workDir)) {
            var plain = JdkTool.jcmd(service.pid(), "Thread.print");
            var withLocks = JdkTool.jcmd(service.pid(), "Thread.print", "-l");

            var ledger1 = DumpEntries.entry(plain.lines(), Deadlocks.LEDGER_1);
            assertThat(DumpEntries.state(ledger1)).isEqualTo("WAITING (parking)");
            assertThat(String.join("\n", ledger1)).contains("(a java.util.concurrent.locks.ReentrantLock$NonfairSync)");
            // the deadlock section is there without -l; -l adds what each thread holds
            assertThat(plain.text())
                    .contains("Found one Java-level deadlock:")
                    .contains("waiting for ownable synchronizer")
                    .contains("which is held by \"" + Deadlocks.LEDGER_2 + "\"")
                    .doesNotContain("Locked ownable synchronizers:");
            var ledger1WithLocks = DumpEntries.entry(withLocks.lines(), Deadlocks.LEDGER_1);
            int heading = ledger1WithLocks.indexOf("   Locked ownable synchronizers:");
            assertThat(heading).isPositive();
            assertThat(ledger1WithLocks.get(heading + 1))
                    .contains("(a java.util.concurrent.locks.ReentrantLock$NonfairSync)");
        }
    }

    @Test
    @DisplayName("M10 §7 · Thread.dump_to_file shows the lock a thread is blocked on but reports no deadlock")
    void jsonDumpHasLocksButNoDeadlockSection(@TempDir Path workDir) throws Exception {
        try (var service = start("monitors", workDir)) {
            Path json = workDir.resolve("threads.json");
            var result = JdkTool.jcmd(service.pid(), "Thread.dump_to_file", "-format=json", json.toString());

            assertThat(result.exitCode()).isZero();
            String text = Files.readString(json);
            assertThat(text)
                    .contains("\"name\": \"" + Deadlocks.TRANSFER_A_TO_B + "\"")
                    .contains("\"state\": \"BLOCKED\"")
                    .contains("\"blockedOn\": \"dev.interview.jvm.m10.s07.Account@")
                    .doesNotContain("Java-level deadlock")
                    .doesNotContainPattern("\"\\w*[Dd]eadlock\\w*\":"); // no deadlock key in the JSON
        }
    }

    private static RunningJvm start(String kind, Path workDir) throws Exception {
        return RunningJvm.start(
                DeadlockedService.class, List.of("-Xmx64m", "-D" + DeadlockedService.KIND + "=" + kind), workDir);
    }
}
