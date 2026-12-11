package dev.interview.jvm.m10.s03;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// Starts `java` from the running JDK with exactly the given arguments, in a working directory, so the class path can
// be a JAR (support.ChildJvm always passes the test class path). Output goes to a file, never to a pipe, because
// -XX:+PrintCompilation and -XX:+PrintFlagsFinal print more than a pipe holds before the child exits.
final class JavaProcess {

    // The container sets these, and the child would echo "Picked up ..." or apply them to the AOT runs.
    private static final List<String> OPTION_VARIABLES =
            List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS");
    private static final long TIMEOUT_SECONDS = 120;
    private static final AtomicInteger RUNS = new AtomicInteger();

    // output: stdout and stderr; classLoads: the -Xlog:class+load file when one was requested, otherwise empty
    record Result(int exitCode, List<String> output, List<String> classLoads) {

        String text() {
            return String.join("\n", output);
        }
    }

    private JavaProcess() {}

    static Result run(Path workDir, List<String> arguments) throws IOException, InterruptedException {
        return start(workDir, arguments, null);
    }

    // Same run with -Xlog:class+load written to its own file in the working directory.
    static Result runLoggingClassLoads(Path workDir, List<String> arguments) throws IOException, InterruptedException {
        Path log = workDir.resolve("class-load-" + RUNS.incrementAndGet() + ".log");
        List<String> withLog = new ArrayList<>();
        withLog.add("-Xlog:class+load:file=" + log);
        withLog.addAll(arguments);
        return start(workDir, withLog, log);
    }

    private static Result start(Path workDir, List<String> arguments, Path classLog)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(arguments);
        Path output = workDir.resolve("output-" + RUNS.incrementAndGet() + ".txt");
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(output.toFile());
        builder.environment().keySet().removeAll(OPTION_VARIABLES);
        Process process = builder.start();
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("java " + arguments + " did not finish in " + TIMEOUT_SECONDS + " s");
        }
        List<String> classLoads = classLog != null && Files.exists(classLog) ? Files.readAllLines(classLog) : List.of();
        return new Result(process.exitValue(), Files.readAllLines(output), classLoads);
    }
}
