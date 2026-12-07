package dev.interview.jvm.m09.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// Every run uses a 64 MB heap; Serial and Parallel get a fixed 32 MB young generation (eden 25.6 MB and two survivor
// spaces of 3.2 MB at the default SurvivorRatio=8). G1 sizes its young generation itself.
class GenerationsTest {

    private static final Pattern RESULT = Pattern.compile("young=(\\d+) full=(\\d+) promoted=(-?\\d+) retained=(\\d+)");
    private static final List<String> SERIAL = List.of("-XX:+UseSerialGC", "-Xms64m", "-Xmx64m", "-Xmn32m");
    private static final long KIB = 1_024;
    private static final long MIB = 1_024 * KIB;

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"-XX:+UseSerialGC -Xmn32m", "-XX:+UseParallelGC -Xmn32m", "-XX:+UseG1GC"})
    @DisplayName("M09 §2 · short-lived objects die in young pauses: no full collection, almost nothing promoted")
    void shortLivedObjects_dieYoung(String collector) throws Exception {
        List<String> options = Stream.concat(
                        Stream.of("-Xms64m", "-Xmx64m", "-Xlog:gc"), Stream.of(collector.split(" ")))
                .toList();

        var result = run(options, 0, 20);
        Probe run = parse(result);

        assertThat(result.lines()).anySatisfy(line -> assertThat(line).contains("Pause Young"));
        assertThat(run.young()).isGreaterThanOrEqualTo(20);
        assertThat(run.full()).isZero();
        assertThat(run.promoted()).isLessThan(MIB); // after allocating several hundred megabytes
    }

    @Test
    @DisplayName(
            "M09 §2 · objects that survive MaxTenuringThreshold young collections are promoted to the old generation")
    void survivorsOlderThanTheThreshold_arePromoted() throws Exception {
        Probe byDefault = probe(SERIAL, 512, 5);
        Probe thresholdTwo = probe(with(SERIAL, "-XX:MaxTenuringThreshold=2"), 512, 5);

        assertThat(byDefault.promoted()).isLessThan(64 * KIB); // still aging in the survivor spaces
        assertThat(thresholdTwo.promoted()).isGreaterThan(512 * KIB); // the retained 512 chunks moved to old
        assertThat(byDefault.full()).isZero();
        assertThat(thresholdTwo.full()).isZero();
    }

    @Test
    @DisplayName("M09 §2 · gc+age logs the age table and the threshold the collector computed")
    void ageTable_showsAgesUpToTheThreshold() throws Exception {
        var result = run(with(SERIAL, "-XX:MaxTenuringThreshold=2", "-Xlog:gc+age=trace"), 512, 5);

        assertThat(result.lines())
                .anySatisfy(line -> assertThat(line).contains("new threshold 2 (max threshold 2)"))
                .anySatisfy(line -> assertThat(line).matches(".*- age +2: +\\d{6,} bytes.*"))
                .noneSatisfy(line -> assertThat(line).contains("- age   3:"));
    }

    @Test
    @DisplayName("M09 §2 · live young objects that overflow a survivor space are promoted at the first collection")
    void survivorOverflow_promotesEarly() throws Exception {
        var result = run(with(SERIAL, "-Xlog:gc+age=debug"), 6_000, 1);
        Probe run = parse(result);

        assertThat(run.promoted()).isGreaterThan(2 * MIB); // about 6 MB live, survivor space 3.2 MB
        assertThat(result.lines()).anySatisfy(line -> assertThat(line).contains("new threshold 1 (max threshold 15)"));
    }

    @Test
    @DisplayName(
            "M09 §2 · when the old generation cannot take the next promotion, Serial runs full collections instead")
    void nearlyFullOldGeneration_turnsCollectionsIntoFullOnes() throws Exception {
        var result = run(with(SERIAL, "-Xlog:gc"), 30_000, 3);
        Probe run = parse(result);

        assertThat(run.full()).isGreaterThanOrEqualTo(1);
        assertThat(result.lines()).anySatisfy(line -> assertThat(line).contains("Pause Full (Allocation Failure)"));
    }

    private record Probe(long young, long full, long promoted, long retained) {}

    private static Probe probe(List<String> options, int retainedKib, int collections) throws Exception {
        return parse(run(options, retainedKib, collections));
    }

    private static ChildJvm.Result run(List<String> options, int retainedKib, int collections) throws Exception {
        var result = ChildJvm.run(
                GenerationProbe.class.getName(),
                options,
                List.of(String.valueOf(retainedKib), String.valueOf(collections)));
        assertThat(result.exitCode()).isZero();
        return result;
    }

    private static Probe parse(ChildJvm.Result result) {
        Matcher matcher = result.lines().stream()
                .map(RESULT::matcher)
                .filter(Matcher::matches)
                .findFirst()
                .orElseThrow();
        return new Probe(
                Long.parseLong(matcher.group(1)),
                Long.parseLong(matcher.group(2)),
                Long.parseLong(matcher.group(3)),
                Long.parseLong(matcher.group(4)));
    }

    private static List<String> with(List<String> base, String... extra) {
        return Stream.concat(base.stream(), Stream.of(extra)).toList();
    }
}
