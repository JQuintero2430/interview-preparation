package dev.interview.jvm.m10.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s05.ClassHistogramRow;
import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R6: two GC.class_histogram runs around a burst of leaking "traffic", compared row by row.
class HistogramGrowthTest {

    private static final String QUOTE = GrowingRegistry.CachedQuote.class.getName();
    private static final String NODE = "java.util.HashMap$Node";

    @Test
    @DisplayName("M10 §8 · two class histograms taken around a leak show the leaking class growing")
    void leakingClassGrows(@TempDir Path workDir) throws Exception {
        try (var service = RunningJvm.start(GrowingRegistry.class, List.of("-Xmx64m"), workDir)) {
            List<String> before =
                    JdkTool.jcmd(service.pid(), "GC.class_histogram").lines();
            Files.createFile(workDir.resolve("grow"));
            awaitLine(service, "size " + GrowingRegistry.BATCH);
            List<String> after =
                    JdkTool.jcmd(service.pid(), "GC.class_histogram").lines();

            assertThat(instances(after, QUOTE) - instances(before, QUOTE)).isEqualTo(GrowingRegistry.BATCH);
            assertThat(instances(after, NODE) - instances(before, NODE)).isGreaterThanOrEqualTo(GrowingRegistry.BATCH);
            // ranked by shallow bytes, the payload arrays come first, not the class that leaks
            assertThat(ClassHistogramRow.parseAll(after).getFirst().className()).isEqualTo("[B");
        }
    }

    private static long instances(List<String> histogram, String className) {
        return ClassHistogramRow.find(histogram, className)
                .map(ClassHistogramRow::instances)
                .orElse(0L);
    }

    private static void awaitLine(RunningJvm service, String line) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!service.output().contains(line)) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("no '" + line + "' in " + service.output());
            }
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
    }
}
