package dev.interview.concurrency.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

// Copy of jvm support.ChildJvm, itself a copy of java-language m06.support.ChildJvm (labs stay independent Maven
// modules,
// SYLLABUS §9 decision 23), plus an overload
// that takes the main class by name and passes program arguments.
// Runs a main class from this test classpath in a fresh JVM, for behavior that ends the JVM itself
// or that is fixed when the JVM starts (such as the default charset).
public final class ChildJvm {

    // The container sets these and the child JVM would echo "Picked up ..." into the output.
    private static final List<String> ECHOED_OPTION_VARIABLES =
            List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS");
    private static final long TIMEOUT_SECONDS = 60;

    private ChildJvm() {}

    public record Result(int exitCode, List<String> lines) {}

    public static Result run(Class<?> mainClass) throws IOException, InterruptedException {
        return run(mainClass, Map.of(), List.of());
    }

    // Output is decoded as UTF-8, so a test can see exactly which bytes the child wrote.
    public static Result run(Class<?> mainClass, Map<String, String> environment, List<String> jvmOptions)
            throws IOException, InterruptedException {
        return run(mainClass.getName(), environment, jvmOptions, List.of());
    }

    public static Result run(String mainClass, List<String> jvmOptions, List<String> programArguments)
            throws IOException, InterruptedException {
        return run(mainClass, Map.of(), jvmOptions, programArguments);
    }

    private static Result run(
            String mainClass, Map<String, String> environment, List<String> jvmOptions, List<String> programArguments)
            throws IOException, InterruptedException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        List<String> command = new ArrayList<>();
        command.add(java.toString());
        command.addAll(jvmOptions);
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), mainClass));
        command.addAll(programArguments);
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeAll(ECHOED_OPTION_VARIABLES);
        builder.environment().putAll(environment);
        Process process = builder.start();
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException(mainClass + " did not finish in " + TIMEOUT_SECONDS + " s");
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Result(process.exitValue(), output.lines().toList());
    }
}
