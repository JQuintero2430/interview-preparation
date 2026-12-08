package dev.interview.jvm.m09.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

// Option names printed in the G1 chapter of the GC Tuning Guide for Java 25 that JDK 25 does not recognize,
// next to the names HotSpot 25 actually has (g1_globals.hpp, gc_globals.hpp), and the G1 options that are experimental.
class G1OptionNamesTest {

    @ParameterizedTest(name = "{0} is unrecognized, {1} starts")
    @CsvSource({
        "-XX:-G1EagerReclaimHumongousObjects, -XX:+UseG1GC",
        "-XX:G1HeapReservePercent=10, -XX:G1ReservePercent=10",
        "-XX:MaxGCPauseTimeMillis=100, -XX:MaxGCPauseMillis=100",
        "-XX:GCPauseTimeInterval=300, -XX:MaxGCPauseMillis=100 -XX:GCPauseIntervalMillis=300"
    })
    @DisplayName("M09 §5 · four option names in the G1 tuning pages are not JDK 25 options")
    void documentedName_isRejected_realNameStarts(String documented, String real) throws Exception {
        var rejected = ChildJvm.run(RegionSizeProbe.class.getName(), List.of("-XX:+UseG1GC", documented), List.of());
        var realOptions = new ArrayList<>(List.of("-XX:+UseG1GC"));
        realOptions.addAll(List.of(real.split(" ")));
        var accepted = ChildJvm.run(RegionSizeProbe.class.getName(), realOptions, List.of());

        assertThat(rejected.exitCode()).isNotZero();
        assertThat(rejected.lines()).anySatisfy(line -> assertThat(line).startsWith("Unrecognized VM option"));
        assertThat(accepted.exitCode()).isZero();
    }

    @Test
    @DisplayName("M09 §5 · GCPauseIntervalMillis alone stops the JVM: it needs MaxGCPauseMillis too")
    void pauseInterval_needsAPauseGoal() throws Exception {
        var result = ChildJvm.run(
                RegionSizeProbe.class.getName(), List.of("-XX:+UseG1GC", "-XX:GCPauseIntervalMillis=1000"), List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines()).contains("GCPauseIntervalMillis cannot be set without setting MaxGCPauseMillis");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {"-XX:G1NewSizePercent=10", "-XX:G1MaxNewSizePercent=50", "-XX:G1MixedGCLiveThresholdPercent=65"})
    @DisplayName(
            "M09 §5 · G1's young-size and live-threshold options are experimental: they need the unlock flag first")
    void experimentalOption_needsUnlock(String option) throws Exception {
        var locked = ChildJvm.run(RegionSizeProbe.class.getName(), List.of("-XX:+UseG1GC", option), List.of());
        var unlocked = ChildJvm.run(
                RegionSizeProbe.class.getName(),
                List.of("-XX:+UseG1GC", "-XX:+UnlockExperimentalVMOptions", option),
                List.of());

        assertThat(locked.exitCode()).isNotZero();
        assertThat(locked.lines())
                .anySatisfy(line -> assertThat(line)
                        .contains("is experimental and must be enabled via -XX:+UnlockExperimentalVMOptions"));
        assertThat(unlocked.exitCode()).isZero();
    }
}
