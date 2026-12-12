package dev.interview.jvm.m10.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.management.HotSpotDiagnosticMXBean;
import dev.interview.jvm.support.ChildJvm;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R1 for the API contract (no dump is written), R4 for the live/all comparison (a small child heap, so dumps stay
// small).
class HeapDumpsTest {

    @Test
    @DisplayName("M10 §8 · dumpHeap with live=true writes a smaller file than live=false after garbage is created")
    void liveDumpLeavesGarbageOut(@TempDir Path dir) throws Exception {
        var result = ChildJvm.run(
                LiveAndAllDumps.class.getName(),
                List.of("-Xmx128m", "-Xmn64m", "-XX:+UseSerialGC"),
                List.of(dir.toString()));

        long all = value(result.lines(), "all ");
        long live = value(result.lines(), "live ");
        assertThat(result.exitCode()).isZero();
        assertThat(live).isGreaterThan(4L * 1024 * 1024); // the retained 4 MB is in both
        assertThat(all - live).isGreaterThan(12L * 1024 * 1024); // most of the 16 MB of garbage is only in "all"
    }

    @Test
    @DisplayName("M10 §8 · dumpHeap refuses a file name without the .hprof suffix")
    void suffixIsRequired(@TempDir Path dir) {
        var diagnostic = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);

        assertThatThrownBy(() -> diagnostic.dumpHeap(dir.resolve("heap.bin").toString(), true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("heapdump file must have .hprof extension");
    }

    private static long value(List<String> lines, String prefix) {
        return lines.stream()
                .filter(line -> line.startsWith(prefix))
                .mapToLong(line -> Long.parseLong(line.substring(prefix.length())))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no '" + prefix + "' line in " + lines));
    }
}
