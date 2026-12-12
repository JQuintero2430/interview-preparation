package dev.interview.jvm.m10.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R6: one dump of BusyService, read the way an operator reads it: what the state says, and what the lock line names.
class ThreadStatesTest {

    @TempDir
    static Path workDir;

    private static RunningJvm service;
    private static List<String> dump;

    @BeforeAll
    static void takeDump() throws Exception {
        service = RunningJvm.start(BusyService.class, List.of("-Xmx64m"), workDir);
        dump = JdkTool.jcmd(service.pid(), "Thread.print").lines();
    }

    @AfterAll
    static void stop() throws InterruptedException {
        service.close();
    }

    @Test
    @DisplayName("M10 §7 · a thread reading from a socket is RUNNABLE in a dump")
    void socketReadIsRunnable() {
        var holder = DumpEntries.entry(dump, BusyService.HOLDER);

        assertThat(DumpEntries.state(holder)).isEqualTo("RUNNABLE");
        assertThat(String.join("\n", holder)).contains("at java.net.Socket$SocketInputStream.read(");
    }

    @Test
    @DisplayName("M10 §7 · threads waiting for a pooled resource are WAITING (parking)")
    void poolWaitersAreParked() {
        var waiters = IntStream.rangeClosed(1, BusyService.WAITERS)
                .mapToObj(i -> DumpEntries.entry(dump, "request-" + i))
                .toList();

        assertThat(waiters).allSatisfy(entry -> {
            assertThat(DumpEntries.state(entry)).isEqualTo("WAITING (parking)");
            assertThat(String.join("\n", entry)).contains("(a java.util.concurrent.Semaphore$NonfairSync)");
        });
        // all five park on the same semaphore, and nothing calls it a deadlock
        assertThat(waiters.stream()
                        .map(e -> DumpEntries.lockAddress(e, "parking to wait for"))
                        .distinct())
                .hasSize(1);
        assertThat(String.join("\n", dump)).doesNotContain("Found one Java-level deadlock");
    }

    @Test
    @DisplayName("M10 §7 · threads blocked on a contended monitor wait for the lock the owner holds")
    void contendedMonitorNamesItsOwner() {
        var owner = DumpEntries.entry(dump, BusyService.CACHE_OWNER);
        String held = DumpEntries.lockAddress(owner, "locked");

        assertThat(DumpEntries.state(owner)).isEqualTo("TIMED_WAITING (sleeping)");
        assertThat(IntStream.rangeClosed(1, BusyService.READERS).mapToObj(i -> "cache-reader-" + i))
                .allSatisfy(name -> {
                    var reader = DumpEntries.entry(dump, name);
                    assertThat(DumpEntries.state(reader)).isEqualTo("BLOCKED (on object monitor)");
                    assertThat(DumpEntries.lockAddress(reader, "waiting to lock"))
                            .isEqualTo(held);
                    assertThat(String.join("\n", reader))
                            .contains("(a dev.interview.jvm.m10.s07.BusyService$PriceCache)");
                });
    }

    @Test
    @DisplayName("M10 §7 · a notified thread that cannot re-enter the monitor is BLOCKED, waiting to re-lock in wait()")
    void notifiedThreadWaitsToRelock() {
        var waiter = DumpEntries.entry(dump, BusyService.NOTIFIED);
        var notifier = DumpEntries.entry(dump, BusyService.NOTIFIER);

        assertThat(DumpEntries.state(waiter)).isEqualTo("BLOCKED (on object monitor)");
        assertThat(DumpEntries.lockAddress(waiter, "waiting to re-lock in wait()"))
                .isEqualTo(DumpEntries.lockAddress(notifier, "locked"));
    }

    @Test
    @DisplayName("M10 §7 · Thread.print leaves out virtual threads; Thread.dump_to_file -format=json lists them")
    void virtualThreadsOnlyInTheNewDump() throws Exception {
        Path json = workDir.resolve("busy.json");
        JdkTool.jcmd(service.pid(), "Thread.dump_to_file", "-format=json", json.toString());
        String text = Files.readString(json);

        assertThat(String.join("\n", dump)).doesNotContain(BusyService.VIRTUAL);
        assertThat(text).contains("\"virtual\": true").contains("\"name\": \"" + BusyService.VIRTUAL + "\"");
        assertThat(text).contains("\"parkBlocker\""); // lock information, added to this format in JDK 25
    }

    @Test
    @DisplayName("M10 §7 · a dump also lists the JVM's own threads, and Reference Handler is RUNNABLE while it waits")
    void jvmThreadsAreListed() {
        assertThat(dump)
                .anyMatch(line -> line.startsWith("\"VM Thread\" "))
                .anyMatch(line -> line.startsWith("\"Finalizer\" #"))
                .anyMatch(line -> line.startsWith("\"Common-Cleaner\" #"))
                .anyMatch(line -> line.startsWith("\"Signal Dispatcher\" #"))
                .anyMatch(line -> line.startsWith("\"Attach Listener\" #"))
                .anyMatch(line -> line.startsWith("\"C2 CompilerThread0\" #"));
        var handler = DumpEntries.entry(dump, "Reference Handler");
        assertThat(DumpEntries.state(handler)).isEqualTo("RUNNABLE");
        assertThat(handler.get(2))
                .contains("Reference.waitForReferencePendingList")
                .contains("Native Method");
    }

    @Test
    @DisplayName("M10 §7 · nid is the Linux thread id")
    void nidIsTheLinuxThreadId() throws Exception {
        assumeTrue(System.getProperty("os.name").equals("Linux"), "/proc is Linux-only");
        var holder = DumpEntries.entry(dump, BusyService.HOLDER);
        long nid = DumpEntries.nid(holder);

        Path comm = Path.of("/proc", String.valueOf(service.pid()), "task", String.valueOf(nid), "comm");
        assertThat(Files.readString(comm).strip()).isEqualTo(BusyService.HOLDER);
        assertThat(DumpEntries.osThreadId(holder)).isEqualTo(nid); // the [n] after #id is the same number
    }
}
