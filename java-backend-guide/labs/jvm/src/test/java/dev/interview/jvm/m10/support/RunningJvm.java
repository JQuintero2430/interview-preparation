package dev.interview.jvm.m10.support;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// A child JVM that stays alive while a test points JDK tools at it. Read-only for every M10 task after SEC-M10-05.
// The child main prints READY on its own line once its state is built, then waits; start() returns only after that
// line arrives, so a tool never attaches to a half-initialized process. A daemon thread copies the child's output to
// a file as it comes (the pipe never fills), and close() kills the child, so try-with-resources always cleans up.
public final class RunningJvm implements AutoCloseable {

    public static final String READY = "ready";

    private static final List<String> OPTION_VARIABLES =
            List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS");
    private static final long START_TIMEOUT_SECONDS = 30;

    private final Process process;
    private final Path outputFile;

    private RunningJvm(Process process, Path outputFile) {
        this.process = process;
        this.outputFile = outputFile;
    }

    public static RunningJvm start(Class<?> mainClass, List<String> jvmOptions, Path workDir)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(jvmOptions);
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), mainClass.getName()));
        ProcessBuilder builder =
                new ProcessBuilder(command).directory(workDir.toFile()).redirectErrorStream(true);
        builder.environment().keySet().removeAll(OPTION_VARIABLES);
        Path outputFile = workDir.resolve(mainClass.getSimpleName() + "-" + System.nanoTime() + ".out");
        Process process = builder.start();
        var running = new RunningJvm(process, outputFile);
        running.awaitReady(copyOutput(process, outputFile));
        return running;
    }

    public long pid() {
        return process.pid();
    }

    public boolean isAlive() {
        return process.isAlive();
    }

    // Everything the child has printed so far.
    public List<String> output() throws IOException {
        return Files.readAllLines(outputFile);
    }

    @Override
    public void close() throws InterruptedException {
        process.destroyForcibly();
        process.waitFor(10, TimeUnit.SECONDS);
    }

    private void awaitReady(CompletableFuture<Void> ready) throws InterruptedException, IOException {
        try {
            ready.get(START_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            close();
            throw new IllegalStateException("child JVM never printed '" + READY + "': " + output(), e);
        }
    }

    // Completes when the READY line is copied; fails if the child's output ends first (the child died).
    private static CompletableFuture<Void> copyOutput(Process process, Path outputFile) {
        var ready = new CompletableFuture<Void>();
        Thread.ofPlatform().daemon().name("running-jvm-output").start(() -> {
            try (BufferedReader in = new BufferedReader(
                            new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
                    BufferedWriter out = Files.newBufferedWriter(outputFile)) {
                String line;
                while ((line = in.readLine()) != null) {
                    out.write(line);
                    out.newLine();
                    out.flush();
                    if (line.equals(READY)) {
                        ready.complete(null);
                    }
                }
            } catch (IOException e) {
                ready.completeExceptionally(new UncheckedIOException(e));
            }
            ready.completeExceptionally(new IllegalStateException("child output ended before '" + READY + "'"));
        });
        return ready;
    }
}
