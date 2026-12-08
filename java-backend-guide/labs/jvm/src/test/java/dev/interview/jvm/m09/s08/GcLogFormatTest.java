package dev.interview.jvm.m09.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m09.s05.CacheChurnWorkload;
import dev.interview.jvm.m09.support.GcLogLines;
import dev.interview.jvm.m09.support.GcLogLines.Pause;
import dev.interview.jvm.support.ChildJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// What unified GC logging (-Xlog) writes, for the s05 CacheChurnWorkload (a 40 MB cache refreshed in a 128 MB
// G1 heap): the pause line's fields, the decorators, and file output with rotation.
class GcLogFormatTest {

    private static final List<String> G1_128M = List.of("-XX:+UseG1GC", "-Xms128m", "-Xmx128m");

    private static List<String> run(String xlog) throws Exception {
        var options = new ArrayList<>(G1_128M);
        options.add(xlog);
        var result = ChildJvm.run(CacheChurnWorkload.class.getName(), options, List.of("40"));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result.lines();
    }

    @Test
    @DisplayName("M09 §8 · a unified GC log line carries the pause kind, cause, heap before and after, and duration")
    void pauseLine_carriesKindCauseHeapAndDuration() throws Exception {
        var log = run("-Xlog:gc");
        List<Pause> pauses = GcLogLines.pauses(log);

        assertThat(log.getFirst()).endsWith("[gc] Using G1");
        assertThat(log.stream().filter(line -> line.contains(" Pause ")).count())
                .isEqualTo(pauses.size());
        assertThat(pauses).hasSizeGreaterThanOrEqualTo(3);
        assertThat(pauses)
                .anySatisfy(p -> assertThat(p.title()).isEqualTo("Pause Young (Normal) (G1 Evacuation Pause)"));
        assertThat(pauses).allSatisfy(p -> {
            assertThat(p.beforeMb()).isLessThanOrEqualTo(p.capacityMb());
            assertThat(p.afterMb()).isLessThanOrEqualTo(p.capacityMb());
            assertThat(p.millis()).isPositive();
            assertThat(p.uptimeSeconds()).isPositive();
        });
        assertThat(pauses.stream().filter(p -> p.title().startsWith("Pause Young")))
                .allSatisfy(p -> assertThat(p.afterMb()).isLessThan(p.beforeMb()));
        // Young pauses get a new GC id each; Remark and Cleanup carry the id of their concurrent cycle.
        assertThat(pauses.stream()
                        .filter(p -> p.title().startsWith("Pause Young"))
                        .mapToInt(Pause::gcId))
                .isSorted()
                .doesNotHaveDuplicates();
        assertThat(pauses.stream().filter(p -> p.title().equals("Pause Remark")))
                .allSatisfy(remark -> assertThat(log)
                        .anySatisfy(
                                line -> assertThat(line).endsWith("GC(" + remark.gcId() + ") Concurrent Mark Cycle")));
    }

    @Test
    @DisplayName("M09 §8 · decorators choose the prefix: time,uptime,level,tags gives a wall-clock time and the uptime")
    void decorators_chooseThePrefix() throws Exception {
        var log = run("-Xlog:gc:stdout:time,uptime,level,tags");

        assertThat(log.stream().filter(line -> line.contains(" Pause ")))
                .isNotEmpty()
                .allSatisfy(
                        line -> assertThat(line)
                                .matches(
                                        "^\\[\\d{4}-\\d{2}-\\d{2}T[^]]+]\\[\\d+\\.\\d{3}s]\\[info]\\[gc] GC\\(\\d+\\) Pause .*"));
    }

    @Test
    @DisplayName("M09 §8 · -Xlog:gc* adds heap, phase, metaspace and CPU lines to each pause; -Xlog:gc has one line")
    void gcStar_addsDetailLines() throws Exception {
        var brief = run("-Xlog:gc");
        var detailed = run("-Xlog:gc*");

        assertThat(brief).allSatisfy(line -> assertThat(line).doesNotContain("[gc,"));
        assertThat(detailed)
                .anySatisfy(line -> assertThat(line).contains("[gc,heap").contains("Eden regions:"))
                .anySatisfy(line -> assertThat(line).contains("[gc,phases").contains("Evacuate Collection Set:"))
                .anySatisfy(line -> assertThat(line).contains("[gc,metaspace").contains("Metaspace:"))
                .anySatisfy(line ->
                        assertThat(line).contains("[gc,cpu").contains("User=").contains("Real="));
    }

    @Test
    @DisplayName("M09 §8 · -Xlog file output with rotation writes the named file and keeps at most filecount archives")
    void fileOutput_rotatesAndBoundsTheFiles(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("gc.log");
        run("-Xlog:gc*=debug:file=" + log + ":uptime,level,tags:filecount=3,filesize=64k");

        List<String> names;
        try (Stream<Path> files = Files.list(dir)) {
            names = files.map(path -> path.getFileName().toString()).sorted().toList();
        }
        assertThat(names).containsExactly("gc.log", "gc.log.0", "gc.log.1", "gc.log.2");
        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files.mapToLong(GcLogFormatTest::size).sum()).isLessThan(4 * 2 * 64 * 1024);
        }
        // The run wrote more than four files' worth, so the oldest lines ("Using G1") were rotated away.
        assertThat(names.stream().map(dir::resolve).flatMap(GcLogFormatTest::lines))
                .noneSatisfy(line -> assertThat(line).endsWith("Using G1"));
    }

    @Test
    @DisplayName("M09 §8 · at start-up an existing log file is archived, unless filecount=0, which overwrites it")
    void restart_archivesTheOldLogUnlessRotationIsOff(@TempDir Path dir) throws Exception {
        Path rotated = dir.resolve("rotated.log");
        Path single = dir.resolve("single.log");
        for (int start = 0; start < 2; start++) {
            run("-Xlog:gc:file=" + rotated);
            run("-Xlog:gc:file=" + single + "::filecount=0");
        }

        assertThat(dir.resolve("rotated.log.0")).exists();
        assertThat(dir.resolve("single.log.0")).doesNotExist();
        assertThat(lines(single).filter(line -> line.endsWith("Using G1"))).hasSize(1);
    }

    private static long size(Path path) {
        try {
            return Files.size(path);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static Stream<String> lines(Path path) {
        try {
            return Files.readAllLines(path).stream();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
