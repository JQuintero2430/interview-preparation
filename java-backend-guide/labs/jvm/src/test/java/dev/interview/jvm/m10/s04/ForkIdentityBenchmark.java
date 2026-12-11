package dev.interview.jvm.m10.s04;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

// Records which process runs each trial: a Trial-level @Setup runs once per fork, before the first iteration, and
// writes the process id into the directory the test passes with -Dm10.forkDir.
@State(Scope.Benchmark)
public class ForkIdentityBenchmark {

    static final String DIRECTORY_PROPERTY = "m10.forkDir";

    private int counter;

    @Setup(Level.Trial)
    public void recordProcess() {
        long pid = ProcessHandle.current().pid();
        Path file = Path.of(System.getProperty(DIRECTORY_PROPERTY), pid + ".pid");
        try {
            Files.writeString(file, Long.toString(pid));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Benchmark
    public int increment() {
        return ++counter;
    }
}
