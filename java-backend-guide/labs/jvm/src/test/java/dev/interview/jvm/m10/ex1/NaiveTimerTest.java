package dev.interview.jvm.m10.ex1;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s01.CompilationLine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Exercise 10.1, criterion 5: the evidence behind the written answer. NaiveTimer calls each sum once. A call that
// is running can leave the interpreter only through on-stack replacement (OSR) at a loop back-edge; HotSpot 25 may
// also compile the method for normal calls at the OSR's tier (compilationPolicy.cpp, call_event: it "equalizes"
// the levels), but a normal C2 (tier 4) compilation needs invocations counted in profiled code, which a single call
// never makes. Whether OSR happens, and when, depends on the machine and the compile queue, so the test asserts the
// permitted set: every tier-4 compilation of the two methods is an OSR one (STYLE-GUIDE §7.5).
class NaiveTimerTest {

    private static final List<String> SUM_METHODS =
            List.of(Sums.class.getName() + "::boxedStream", Sums.class.getName() + "::arrayLoop");

    @Test
    @DisplayName("Ex10.1 · (5) the naive timer measures each sum on its only call: neither method gets C2 code for a"
            + " normal call; any C2 code is an OSR version of the running loop")
    void naiveTimerMeasuresColdCode(@TempDir Path workDir) throws Exception {
        Path stdout = workDir.resolve("stdout.txt");
        Path vmOutput = workDir.resolve("vm.txt");
        // PrintCompilation goes to the VM's own output stream, kept apart from the program's lines (a pipe would
        // also fill up before the child exits, so both go to files).
        ProcessBuilder builder = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-XX:+PrintCompilation",
                        "-XX:+DisplayVMOutputToStderr",
                        "-cp",
                        System.getProperty("java.class.path"),
                        NaiveTimer.class.getName())
                .redirectOutput(stdout.toFile())
                .redirectError(vmOutput.toFile());
        builder.environment().keySet().removeAll(List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"));
        Process process = builder.start();
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();

        assertThat(process.exitValue()).isZero();
        assertThat(Files.readAllLines(stdout))
                .anyMatch(line -> line.startsWith("boxed stream "))
                .anyMatch(line -> line.startsWith("array loop "));
        List<String> vmLines = Files.readAllLines(vmOutput);
        List<CompilationLine> c2 = SUM_METHODS.stream()
                .flatMap(method -> CompilationLine.forMethod(vmLines, method).stream())
                .filter(line -> line.installedCode() && line.tier() == 4)
                .toList();
        assertThat(c2).allMatch(CompilationLine::isOsr);
        assertThat(vmLines).anyMatch(line -> CompilationLine.parse(line).isPresent()); // the log was really read
    }
}
