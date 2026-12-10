package dev.interview.jvm.m09.ex3;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m09.s05.G1Regions;
import dev.interview.jvm.support.ChildJvm;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// Exercise 09.3: the given ReportBuilder against ChunkedReportBuilder, observed in G1 logs of child JVMs. Each run
// serves the same 2,000-row report (614,030 bytes) 300 times in a 128 MB heap.
class HumongousReportTest {

    private static final long MB = 1024 * 1024;
    // A byte[] has a 16-byte header with compressed class pointers (08 §2).
    private static final int ARRAY_HEADER = 16;
    private static final int REPORT_BYTES = 614_030;
    // ByteArrayOutputStream grows from 32 bytes to the 337 the first row needs, then doubles: 337 * 2^11.
    private static final int GROWTH_BUFFER_BYTES = 690_176;
    private static final Pattern HUMONGOUS_REGIONS = Pattern.compile("Humongous regions: (\\d+)->\\d+");
    private static final Pattern HUMONGOUS_OBJECT = Pattern.compile("Humongous region \\d+ \\(object size (\\d+) ");

    @TempDir
    Path logs;

    private record GcLog(List<Integer> humongousBeforePause, List<Long> humongousObjectSizes, List<String> lines) {

        boolean sawHumongous() {
            return humongousBeforePause.stream().anyMatch(regions -> regions > 0) || !humongousObjectSizes.isEmpty();
        }
    }

    private GcLog serve(String builder, int rows, String regionSize) throws Exception {
        Path log = logs.resolve(builder + "-" + rows + "-" + regionSize + ".log");
        var result = ChildJvm.run(
                ReportWorkload.class.getName(),
                List.of(
                        "-XX:+UseG1GC",
                        "-Xms128m",
                        "-Xmx128m",
                        "-XX:G1HeapRegionSize=" + regionSize,
                        "-Xlog:gc,gc+heap=info,gc+humongous=debug:file=" + log),
                List.of(builder, String.valueOf(rows), "300"));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        List<String> lines = Files.readAllLines(log);
        return new GcLog(
                matches(lines, HUMONGOUS_REGIONS).stream().map(Integer::valueOf).toList(),
                matches(lines, HUMONGOUS_OBJECT).stream().map(Long::valueOf).toList(),
                lines);
    }

    private static List<String> matches(List<String> lines, Pattern pattern) {
        List<String> found = new ArrayList<>();
        for (String line : lines) {
            Matcher matcher = pattern.matcher(line);
            if (matcher.find()) {
                found.add(matcher.group(1));
            }
        }
        return found;
    }

    // HotSpot prints the object size including the header, rounded up to 8 bytes.
    private static boolean isArrayOf(long objectSize, int length) {
        return objectSize >= length + ARRAY_HEADER && objectSize < length + ARRAY_HEADER + 8;
    }

    private static List<String> probe(String... jvmOptions) throws Exception {
        var result = ChildJvm.run(ChunkSizeProbe.class.getName(), List.of(jvmOptions), List.of("10000"));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result.lines();
    }

    @Test
    @DisplayName("Ex09.3 · (1) the given ReportBuilder allocates humongous arrays under G1 with 1 MB regions")
    void legacyBuilder_allocatesHumongousArrays() throws Exception {
        var log = serve("legacy", 2_000, "1m");

        assertThat(log.humongousBeforePause())
                .isNotEmpty()
                .anySatisfy(regions -> assertThat(regions).isPositive());
        assertThat(log.humongousObjectSizes())
                .anySatisfy(size -> assertThat(isArrayOf(size, REPORT_BYTES)).isTrue());
        assertThat(log.humongousObjectSizes())
                .anySatisfy(
                        size -> assertThat(isArrayOf(size, GROWTH_BUFFER_BYTES)).isTrue());
    }

    @ParameterizedTest(name = "{0} rows")
    @ValueSource(ints = {0, 1, 2_000, 4_000, 10_000})
    @DisplayName("Ex09.3 · (2) ChunkedReportBuilder writes exactly the bytes ReportBuilder returns")
    void chunkedBuilder_isByteIdentical(int rows) throws Exception {
        var report = Report.sample(rows);
        byte[] expected = new ReportBuilder().build(report);

        var chunked = new ChunkedReportBuilder(ChunkSizing.forRegion(MB)).build(report);
        var written = new ByteArrayOutputStream();
        chunked.writeTo(written);

        assertThat(chunked.size()).isEqualTo(expected.length);
        assertThat(written.toByteArray()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} MB regions")
    @ValueSource(longs = {1, 2, 4, 32})
    @DisplayName("Ex09.3 · (2) every chunk, with its array header, stays below half a region")
    void everyChunk_staysBelowHalfARegion(long regionMb) {
        long region = regionMb * MB;
        var chunked = new ChunkedReportBuilder(ChunkSizing.forRegion(region)).build(Report.sample(10_000));

        assertThat(chunked.chunkCapacities())
                .hasSizeGreaterThan(1)
                .allSatisfy(capacity -> assertThat(G1Regions.isHumongous(capacity + ARRAY_HEADER, region))
                        .isFalse());
    }

    @Test
    @DisplayName("Ex09.3 · (3) the same run with ChunkedReportBuilder logs no humongous allocation")
    void chunkedBuilder_allocatesNoHumongousArray() throws Exception {
        var log = serve("chunked", 2_000, "1m");

        assertThat(log.humongousBeforePause())
                .isNotEmpty()
                .allSatisfy(regions -> assertThat(regions).isZero());
        assertThat(log.humongousObjectSizes()).isEmpty();
        assertThat(log.lines()).noneSatisfy(line -> assertThat(line).contains("G1 Humongous Allocation"));
    }

    @Test
    @DisplayName("Ex09.3 · (4) the chunk limit follows the region size the JVM reports: 1 MB and 4 MB regions")
    void chunkLimit_followsTheReportedRegionSize() throws Exception {
        assertThat(probe("-XX:+UseG1GC", "-Xmx128m", "-XX:G1HeapRegionSize=1m"))
                .containsExactly("region=1048576", "maxChunk=262144", "largestChunk=262144");
        assertThat(probe("-XX:+UseG1GC", "-Xmx128m", "-XX:G1HeapRegionSize=4m"))
                .containsExactly("region=4194304", "maxChunk=1048576", "largestChunk=1048576");
    }

    @Test
    @DisplayName("Ex09.3 · (4) without G1 the limit falls back to a quarter of G1's smallest region")
    void chunkLimit_withoutG1_fallsBack() throws Exception {
        assertThat(probe("-XX:+UseSerialGC", "-Xmx128m"))
                .containsExactly("region=0", "maxChunk=262144", "largestChunk=262144");
    }

    @Test
    @DisplayName("Ex09.3 · (5) 2 MB regions absorb the 600 KB report, but not a report twice as large")
    void largerRegions_onlyMoveTheThreshold() throws Exception {
        assertThat(G1Regions.isHumongous(REPORT_BYTES + ARRAY_HEADER, MB)).isTrue();
        assertThat(G1Regions.isHumongous(REPORT_BYTES + ARRAY_HEADER, 2 * MB)).isFalse();

        assertThat(serve("legacy", 2_000, "2m").sawHumongous()).isFalse();
        assertThat(serve("legacy", 4_000, "2m").sawHumongous()).isTrue();
    }
}
