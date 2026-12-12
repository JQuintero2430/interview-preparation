package dev.interview.jvm.m10.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m09.s09.SafepointLogLine;
import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R6: what the heap-walking and thread-dumping commands cost the target, read from the target's own GC and
// safepoint logs (written to files, because the child keeps running while the test reads them).
class HeapWalkCostTest {

    private static final String HISTOGRAM_GC = "Pause Full (Heap Inspection Initiated GC)";
    private static final String HEAP_DUMP_GC = "Pause Full (Heap Dump Initiated GC)";

    @Test
    @DisplayName("M10 §5 · GC.class_histogram runs a full collection first, unless -all")
    void histogramCollectsFirstUnlessAll(@TempDir Path workDir) throws Exception {
        Path gcLog = workDir.resolve("gc.log");
        try (var target = RunningJvm.start(DiagnosticTarget.class, gcLogOptions(gcLog), workDir)) {
            JdkTool.jcmd(target.pid(), "GC.class_histogram");
            long afterLiveHistogram = count(gcLog, HISTOGRAM_GC);

            JdkTool.jcmd(target.pid(), "GC.class_histogram", "-all");

            assertThat(afterLiveHistogram).isEqualTo(1);
            assertThat(count(gcLog, HISTOGRAM_GC)).isEqualTo(1); // -all walked the heap without collecting
        }
    }

    @Test
    @DisplayName("M10 §5 · GC.heap_dump writes an HPROF file and collects first, unless -all")
    void heapDumpWritesHprofAndCollectsFirstUnlessAll(@TempDir Path workDir) throws Exception {
        Path gcLog = workDir.resolve("gc.log");
        Path live = workDir.resolve("live.hprof");
        Path all = workDir.resolve("all.hprof");
        try (var target = RunningJvm.start(DiagnosticTarget.class, gcLogOptions(gcLog), workDir)) {
            var dump = JdkTool.jcmd(target.pid(), "GC.heap_dump", live.toString());
            long afterLiveDump = count(gcLog, HEAP_DUMP_GC);
            JdkTool.jcmd(target.pid(), "GC.heap_dump", "-all", all.toString());

            assertThat(dump.text()).contains("Heap dump file created");
            assertThat(header(live)).isEqualTo("JAVA PROFILE 1.0.2");
            assertThat(Files.size(all)).isPositive();
            assertThat(afterLiveDump).isEqualTo(1);
            assertThat(count(gcLog, HEAP_DUMP_GC)).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("M10 §5 · histograms, thread dumps and heap dumps run as safepoint operations")
    void heapAndThreadCommandsStopTheWorld(@TempDir Path workDir) throws Exception {
        Path safepointLog = workDir.resolve("safepoint.log");
        List<String> options = List.of("-Xmx64m", "-Xlog:safepoint=info:file=" + safepointLog);
        try (var target = RunningJvm.start(DiagnosticTarget.class, options, workDir)) {
            JdkTool.jcmd(target.pid(), "GC.class_histogram");
            JdkTool.jcmd(target.pid(), "Thread.print");
            JdkTool.jcmd(
                    target.pid(), "GC.heap_dump", workDir.resolve("h.hprof").toString());

            List<String> operations = Files.readAllLines(safepointLog).stream()
                    .map(SafepointLogLine::parse)
                    .flatMap(Optional::stream)
                    .map(SafepointLogLine::operation)
                    .toList();
            assertThat(operations).contains("GC_HeapInspection", "PrintThreads", "FindDeadlocks", "HeapDumper");
        }
    }

    private static List<String> gcLogOptions(Path gcLog) {
        return List.of("-Xmx64m", "-XX:+UseG1GC", "-Xlog:gc:file=" + gcLog);
    }

    private static long count(Path log, String text) throws IOException {
        return Files.readAllLines(log).stream()
                .filter(line -> line.contains(text))
                .count();
    }

    private static String header(Path hprof) throws IOException {
        try (InputStream in = Files.newInputStream(hprof)) {
            return new String(in.readNBytes(18), StandardCharsets.US_ASCII);
        }
    }
}
