package dev.interview.jvm.m10.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R6: JDK tools pointed at a running child JVM (DiagnosticTarget), the way an operator uses them on a live service.
class JcmdCommandsTest {

    private static final Pattern NID = Pattern.compile("nid=(\\d+)");

    @Test
    @DisplayName("M10 §5 · jcmd VM.flags shows the flags a running JVM was started with")
    void vmFlagsShowsTheStartupFlags(@TempDir Path workDir) throws Exception {
        try (var target = RunningJvm.start(DiagnosticTarget.class, List.of("-Xmx48m"), workDir)) {
            var flags = JdkTool.jcmd(target.pid(), "VM.flags");

            assertThat(flags.exitCode()).isZero();
            assertThat(flags.text()).contains("-XX:MaxHeapSize=50331648"); // 48 MiB, as -Xmx48m set it
        }
    }

    @Test
    @DisplayName("M10 §5 · jcmd GC.class_histogram lists the classes with the most instances")
    void classHistogramCountsTheKeptInstances(@TempDir Path workDir) throws Exception {
        try (var target = RunningJvm.start(DiagnosticTarget.class, List.of("-Xmx64m"), workDir)) {
            var histogram = JdkTool.jcmd(target.pid(), "GC.class_histogram");

            var parcels = ClassHistogramRow.find(histogram.lines(), Parcel.class.getName())
                    .orElseThrow();
            assertThat(parcels.instances()).isGreaterThanOrEqualTo(DiagnosticTarget.PARCELS);
            assertThat(parcels.rank()).isLessThanOrEqualTo(10);
        }
    }

    @Test
    @DisplayName("M10 §5 · jstack and jcmd Thread.print show the same named thread")
    void jstackAndThreadPrintAgree(@TempDir Path workDir) throws Exception {
        try (var target = RunningJvm.start(DiagnosticTarget.class, List.of("-Xmx64m"), workDir)) {
            var threadPrint = JdkTool.jcmd(target.pid(), "Thread.print");
            var jstack = JdkTool.run("jstack", String.valueOf(target.pid()));

            String fromJcmd = workerHeader(threadPrint.lines());
            String fromJstack = workerHeader(jstack.lines());
            assertThat(threadPrint.text()).contains("Full thread dump");
            assertThat(jstack.text()).contains("Full thread dump");
            assertThat(nid(fromJcmd)).isEqualTo(nid(fromJstack)); // the same OS thread in both dumps
        }
    }

    @Test
    @DisplayName("M10 §5 · jinfo and jcmd VM.set_flag change a manageable flag at run time")
    void manageableFlagChangesAtRunTime(@TempDir Path workDir) throws Exception {
        try (var target = RunningJvm.start(DiagnosticTarget.class, List.of("-Xmx64m"), workDir)) {
            long pid = target.pid();
            assertThat(JdkTool.jcmd(pid, "VM.flags").text()).doesNotContain("HeapDumpOnOutOfMemoryError");

            var set = JdkTool.jcmd(pid, "VM.set_flag", "HeapDumpOnOutOfMemoryError", "true");
            assertThat(set.text()).contains("Command executed successfully");
            assertThat(JdkTool.jcmd(pid, "VM.flags").text()).contains("-XX:+HeapDumpOnOutOfMemoryError");

            JdkTool.run("jinfo", "-flag", "-HeapDumpOnOutOfMemoryError", String.valueOf(pid));
            assertThat(JdkTool.run("jinfo", "-flag", "HeapDumpOnOutOfMemoryError", String.valueOf(pid))
                            .text())
                    .contains("-XX:-HeapDumpOnOutOfMemoryError");
        }
    }

    @Test
    @DisplayName("M10 §5 · jcmd VM.set_flag refuses a flag that is not manageable")
    void nonManageableFlagIsRefused(@TempDir Path workDir) throws Exception {
        try (var target = RunningJvm.start(DiagnosticTarget.class, List.of("-Xmx64m"), workDir)) {
            var refused = JdkTool.jcmd(target.pid(), "VM.set_flag", "MaxHeapSize", "1073741824");

            assertThat(refused.text()).contains("only 'writeable' flags can be set");
            assertThat(JdkTool.jcmd(target.pid(), "VM.flags").text()).contains("-XX:MaxHeapSize=67108864");
        }
    }

    @Test
    @DisplayName("M10 §5 · jstat -gcutil prints one line of utilization per sample")
    void jstatPrintsOneLinePerSample(@TempDir Path workDir) throws Exception {
        try (var target = RunningJvm.start(DiagnosticTarget.class, List.of("-Xmx64m", "-XX:+UseG1GC"), workDir)) {
            var jstat = JdkTool.run("jstat", "-gcutil", String.valueOf(target.pid()), "100", "3");

            var samples = JstatSample.parse(jstat.lines());
            assertThat(jstat.exitCode()).isZero();
            assertThat(samples).hasSize(3);
            assertThat(samples.getFirst().columns())
                    .containsExactly(
                            "S0", "S1", "E", "O", "M", "CCS", "YGC", "YGCT", "FGC", "FGCT", "CGC", "CGCT", "GCT");
            assertThat(samples.getFirst().utilization("O")).isPresent();
        }
    }

    private static String workerHeader(List<String> dump) {
        return dump.stream()
                .filter(line -> line.startsWith("\"" + DiagnosticTarget.WORKER_NAME + "\""))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no " + DiagnosticTarget.WORKER_NAME + " in " + dump));
    }

    private static String nid(String threadHeader) {
        Matcher matcher = NID.matcher(threadHeader);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
