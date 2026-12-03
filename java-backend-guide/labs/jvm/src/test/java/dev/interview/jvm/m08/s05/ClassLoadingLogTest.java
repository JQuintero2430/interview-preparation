package dev.interview.jvm.m08.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// What HotSpot's unified logging shows about loading and unloading, observed in a child JVM. The log goes to a
// file: one line per loaded class is more than a process pipe buffers while the parent waits for the exit.
class ClassLoadingLogTest {

    @TempDir
    static Path dir;

    private static ChildJvm.Result probe;
    private static List<String> log;

    @BeforeAll
    static void runProbeWithClassLogging() throws Exception {
        Path logFile = dir.resolve("classes.log");
        probe = ChildJvm.run(
                ClassLoadingLogProbe.class.getName(),
                List.of("-Xlog:class+load=info,class+unload=info:file=" + logFile),
                List.of());
        log = Files.readAllLines(logFile);
    }

    @Test
    @DisplayName("M08 §5 · -Xlog:class+load names where each class came from")
    void classLoadLog_namesTheSource() {
        assertThat(probe.exitCode()).isZero();
        assertThat(log)
                .anyMatch(line -> line.matches(
                        ".*\\[class,load\\] java\\.lang\\.Object source: (shared objects file|jrt:/java\\.base)"))
                .anyMatch(line -> line.matches(
                        ".*\\[class,load\\] " + ClassLoadingLogProbe.class.getName() + " source: file:.*/"))
                .anyMatch(line -> line.matches(".*\\[class,load\\] Widget source: __JVM_DefineClass__"));
    }

    @Test
    @DisplayName("M08 §5 · -Xlog:class+unload reports a class once its loader is collected")
    void classUnloadLog_afterTheLoaderIsCollected() {
        assertThat(probe.lines()).contains("loader collected: true");
        assertThat(log).anyMatch(line -> line.matches(".*\\[class,unload\\] unloading class Widget 0x\\p{XDigit}+"));
    }

    @Test
    @DisplayName("M08 §5 · the java.ext.dirs property stops the JVM from starting")
    void extDirs_isRejected() throws Exception {
        ChildJvm.Result result =
                ChildJvm.run(ClassLoadingLogProbe.class.getName(), List.of("-Djava.ext.dirs=lib/ext"), List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines()).contains("-Djava.ext.dirs=lib/ext is not supported.  Use -classpath instead.");
    }
}
