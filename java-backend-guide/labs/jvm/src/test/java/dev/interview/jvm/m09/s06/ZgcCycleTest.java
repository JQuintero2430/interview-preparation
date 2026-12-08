package dev.interview.jvm.m09.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Generational ZGC as -Xlog prints it, for LiveSetChurn (40 MB live, 2,000 MB allocated as fast as one thread can).
class ZgcCycleTest {

    private static final Pattern PAUSE = Pattern.compile("[yYO]: (Pause [A-Za-z ()]+?) [0-9.]+ms$");

    @TempDir
    Path dir;

    private static ChildJvm.Result churn(String heap, String... extra) throws Exception {
        var options = new ArrayList<>(List.of("-XX:+UseZGC", "-Xmx" + heap));
        options.addAll(List.of(extra));
        var result = ChildJvm.run(LiveSetChurn.class.getName(), options, List.of("40", "2000", "beans"));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result;
    }

    @Test
    @DisplayName("M09 §6 · generational ZGC logs minor (young) and major (whole-heap) collections")
    void logsMinorAndMajorCollections() throws Exception {
        var log = churn("512m", "-Xlog:gc").lines();

        assertThat(log).anyMatch(line -> line.contains("Using The Z Garbage Collector"));
        assertThat(log).anyMatch(line -> line.contains("Minor Collection ("));
        assertThat(log).anyMatch(line -> line.contains("Major Collection ("));
    }

    @Test
    @DisplayName("M09 §6 · ZGC stops the application only to start marking, end marking and start relocation")
    void pausesAreOnlyMarkStartMarkEndRelocateStart() throws Exception {
        Path file = dir.resolve("gc.log");
        churn("512m", "-Xlog:gc+phases=info:file=" + file);
        var log = Files.readAllLines(file);

        var pauses = log.stream()
                .map(PAUSE::matcher)
                .filter(java.util.regex.Matcher::find)
                .map(m -> m.group(1))
                .distinct()
                .toList();
        assertThat(pauses)
                .isNotEmpty()
                .allMatch(name -> name.equals("Pause Mark Start")
                        || name.equals("Pause Mark Start (Major)")
                        || name.equals("Pause Mark End")
                        || name.equals("Pause Relocate Start"));
        assertThat(log).anyMatch(line -> line.contains("Concurrent Mark "));
        assertThat(log).anyMatch(line -> line.contains("Concurrent Relocate "));
    }

    @Test
    @DisplayName("M09 §6 · without heap headroom ZGC stalls the allocating thread; with headroom it does not")
    void allocationStall_onlyWithoutHeadroom() throws Exception {
        var tight = churn("128m", "-Xlog:gc").lines();
        var roomy = churn("1g", "-Xlog:gc").lines();

        assertThat(tight).anyMatch(line -> line.contains("Allocation Stall (main)"));
        assertThat(roomy).noneMatch(line -> line.contains("Allocation Stall (main)"));
    }

    @Test
    @DisplayName("M09 §6 · ZGC's Cycles beans include concurrent time; its Pauses beans count only the pauses")
    void cycleBeansIncludeConcurrentTime() throws Exception {
        var beans = churn("512m").lines().stream()
                .filter(line -> line.startsWith("bean|"))
                .map(line -> line.split("\\|"))
                .toList();

        long cycleMs = sumTime(beans, "Cycles");
        long pauseMs = sumTime(beans, "Pauses");
        long pauseCount = beans.stream()
                .filter(b -> b[1].endsWith("Pauses"))
                .mapToLong(b -> Long.parseLong(b[2]))
                .sum();

        assertThat(pauseCount).isPositive();
        assertThat(cycleMs).isGreaterThan(pauseMs);
    }

    private static long sumTime(List<String[]> beans, String suffix) {
        return beans.stream()
                .filter(b -> b[1].endsWith(suffix))
                .mapToLong(b -> Long.parseLong(b[3]))
                .sum();
    }
}
