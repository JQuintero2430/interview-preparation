package dev.interview.jvm.m10.smoke;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openjdk.jmh.results.RunResult;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.options.OptionsBuilder;
import org.openjdk.jmh.runner.options.TimeValue;

class M10LabSmokeTest {

    @Test
    @DisplayName("M10 smoke · -XX:+PrintCompilation shows a hot method being JIT-compiled")
    void printCompilation_showsTheHotMethod() throws Exception {
        String method = HotMethodProbe.class.getName() + "::work";
        var result = ChildJvm.run(
                HotMethodProbe.class.getName(),
                List.of("-XX:+PrintCompilation", "-XX:CompileCommand=quiet", "-XX:CompileOnly=" + method),
                List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).anySatisfy(line -> assertThat(line).contains(method));
    }

    @Test
    @DisplayName("M10 smoke · jcmd attaches to a running JVM and prints its version")
    void jcmd_printsTheVersionOfARunningJvm() throws Exception {
        List<String> lines =
                runJdkTool("jcmd", String.valueOf(ProcessHandle.current().pid()), "VM.version");

        assertThat(lines).anySatisfy(line -> assertThat(line).startsWith("JDK 25"));
    }

    @Test
    @DisplayName("M10 smoke · a JMH benchmark runs in a forked JVM and reports a score")
    void jmh_runsABenchmark(@TempDir Path workDir) throws Exception {
        var options = new OptionsBuilder()
                .include(SmokeBenchmark.class.getName())
                .forks(1)
                .warmupIterations(1)
                .warmupTime(TimeValue.milliseconds(200))
                .measurementIterations(1)
                .measurementTime(TimeValue.milliseconds(200))
                .shouldFailOnError(true)
                .output(workDir.resolve("jmh.log").toString()) // keeps JMH's report out of the build log
                .build();

        var results = new Runner(options).run();

        assertThat(results).hasSize(1);
        RunResult only = results.iterator().next();
        assertThat(only.getPrimaryResult().getScore()).isPositive();
    }

    private static List<String> runJdkTool(String tool, String... arguments) throws IOException, InterruptedException {
        Path executable = Path.of(System.getProperty("java.home"), "bin", tool);
        List<String> command = new ArrayList<>();
        command.add(executable.toString());
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeAll(List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"));
        Process process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException(tool + " did not finish in 60 s");
        }
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .lines()
                .toList();
    }
}
