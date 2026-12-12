package dev.interview.jvm.m10.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s05.DiagnosticTarget;
import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import dev.interview.jvm.support.ChildJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R6 + R4: controlling JFR from outside the process (jcmd JFR.*), reading files with the jfr tool, and what a
// default recording contains about the process that made it.
class JfrCommandsTest {

    @Test
    @DisplayName("M10 §6 · jcmd JFR.start and JFR.dump write a recording that jfr summary reads")
    void jcmdStartsAndDumpsARecording(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("incident.jfr");
        try (var target = RunningJvm.start(DiagnosticTarget.class, List.of("-Xmx64m"), dir)) {
            var start = JdkTool.jcmd(target.pid(), "JFR.start", "name=incident");
            var dump = JdkTool.jcmd(target.pid(), "JFR.dump", "name=incident", "filename=" + file);
            var stop = JdkTool.jcmd(target.pid(), "JFR.stop", "name=incident");

            assertThat(start.text()).contains("Started recording");
            assertThat(dump.text()).contains("Dumped recording \"incident\"");
            assertThat(stop.exitCode()).isZero();
            assertThat(target.isAlive()).isTrue();
        }
        var summary = JdkTool.run("jfr", "summary", file.toString());
        assertThat(summary.exitCode()).isZero();
        assertThat(summary.text()).contains("jdk.JVMInformation", "jdk.GCConfiguration");
    }

    @Test
    @DisplayName("M10 §6 · a continuous recording started at launch keeps running and is dumped on demand")
    void continuousRecordingIsDumpedOnDemand(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("on-demand.jfr");
        List<String> options = List.of("-Xmx64m", "-XX:StartFlightRecording=name=continuous,maxage=30m,maxsize=100m");
        try (var target = RunningJvm.start(DiagnosticTarget.class, options, dir)) {
            var check = JdkTool.jcmd(target.pid(), "JFR.check");
            var dump = JdkTool.jcmd(target.pid(), "JFR.dump", "name=continuous", "filename=" + file);
            var checkAfterDump = JdkTool.jcmd(target.pid(), "JFR.check");

            assertThat(target.output()).anyMatch(line -> line.contains("Started recording 1."));
            assertThat(check.text()).contains("name=continuous maxsize=100.0MB maxage=30m (running)");
            assertThat(dump.exitCode()).isZero();
            assertThat(checkAfterDump.text()).contains("(running)");
        }
        assertThat(Files.size(file)).isPositive();
        assertThat(RecordedEvents.named(file, "jdk.JVMInformation")).isNotEmpty();
    }

    @Test
    @DisplayName(
            "M10 §6 · a default recording holds system properties, JVM arguments and environment variables as given")
    void recordingHoldsTheProcessConfiguration(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("service.jfr");
        var child = ChildJvm.run(
                ConfiguredService.class,
                Map.of("ORDERS_API_TOKEN", "token-from-env"),
                List.of("-XX:StartFlightRecording:filename=" + file, "-Dorders.db.password=s3cret-in-flag"));
        assertThat(child.exitCode()).isZero();

        assertThat(RecordedEvents.named(file, "jdk.InitialSystemProperty"))
                .anySatisfy(property -> assertThat(property.getString("value")).isEqualTo("s3cret-in-flag"));
        assertThat(RecordedEvents.named(file, "jdk.InitialEnvironmentVariable"))
                .anySatisfy(variable -> assertThat(variable.getString("value")).isEqualTo("token-from-env"));
        assertThat(RecordedEvents.named(file, "jdk.JVMInformation"))
                .allSatisfy(info -> assertThat(info.getString("jvmArguments")).contains("s3cret-in-flag"));
    }

    @Test
    @DisplayName("M10 §6 · jfr scrub removes the named event types and nothing else")
    void scrubRemovesOnlyTheNamedEvents(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("service.jfr");
        Path scrubbed = dir.resolve("service-scrubbed.jfr");
        ChildJvm.run(
                ConfiguredService.class,
                Map.of("ORDERS_API_TOKEN", "token-from-env"),
                List.of("-XX:StartFlightRecording:filename=" + file, "-Dorders.db.password=s3cret-in-flag"));

        var scrub = JdkTool.run(
                "jfr",
                "scrub",
                "--exclude-events",
                "InitialSystemProperty,InitialEnvironmentVariable",
                file.toString(),
                scrubbed.toString());

        assertThat(scrub.exitCode()).isZero();
        assertThat(RecordedEvents.named(scrubbed, "jdk.InitialSystemProperty")).isEmpty();
        assertThat(RecordedEvents.named(scrubbed, "jdk.InitialEnvironmentVariable"))
                .isEmpty();
        assertThat(RecordedEvents.named(scrubbed, "jdk.JVMInformation"))
                .allSatisfy(info -> assertThat(info.getString("jvmArguments")).contains("s3cret-in-flag"));
    }
}
