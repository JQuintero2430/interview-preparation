package dev.interview.jvm.m10.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

// Runs a tool from the running JDK's bin directory (jcmd, jstack, jmap, jstat, jinfo, jps) and returns its exit code
// and output. Read-only for every M10 task after SEC-M10-05.
// Output goes to a temporary file, not a pipe: a class histogram or a thread dump can be larger than a pipe holds,
// and a tool blocked on a full pipe would never exit.
public final class JdkTool {

    // The container sets these, and each tool would echo "Picked up ..." into its output.
    private static final List<String> OPTION_VARIABLES =
            List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS");
    private static final long TIMEOUT_SECONDS = 60;

    private JdkTool() {}

    public record Result(int exitCode, List<String> lines) {

        public String text() {
            return String.join("\n", lines);
        }
    }

    public static Result run(String tool, String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", tool).toString());
        command.addAll(List.of(arguments));
        Path output = Files.createTempFile("m10-" + tool + "-", ".txt");
        try {
            ProcessBuilder builder =
                    new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
            builder.environment().keySet().removeAll(OPTION_VARIABLES);
            Process process = builder.start();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException(
                        tool + " " + List.of(arguments) + " did not finish in " + TIMEOUT_SECONDS + " s");
            }
            return new Result(process.exitValue(), Files.readAllLines(output));
        } finally {
            Files.deleteIfExists(output);
        }
    }

    // Convenience for the most common case: jcmd <pid> <command> [options].
    public static Result jcmd(long pid, String... commandAndOptions) throws IOException, InterruptedException {
        List<String> arguments = new ArrayList<>();
        arguments.add(String.valueOf(pid));
        arguments.addAll(List.of(commandAndOptions));
        return run("jcmd", arguments.toArray(String[]::new));
    }
}
