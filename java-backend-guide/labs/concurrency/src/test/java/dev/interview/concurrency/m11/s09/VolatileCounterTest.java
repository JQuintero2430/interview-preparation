package dev.interview.concurrency.m11.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.support.InMemoryCompiler;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.spi.ToolProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;

// M11 §9: volatile does not make count++ atomic. The racy counter is asserted only against its permitted range; javap
// shows that volatile changes the field's flags and leaves the three-step increment as it was; javac rejects a field
// that is both final and volatile.
class VolatileCounterTest {

    private static final int THREADS = 2;
    private static final int INCREMENTS = 10_000;
    private static final Duration BOUND = Duration.ofSeconds(10);

    @RepeatedTest(20)
    @DisplayName("M11 §9 · a volatile counter incremented by two threads ends at most at 20,000")
    void volatileCounter_endsWithinThePermittedRange(TestReporter reporter) throws InterruptedException {
        VolatileCounter counter = new VolatileCounter();

        runTogether(() -> {
            for (int i = 0; i < INCREMENTS; i++) {
                counter.increment();
            }
        });

        // Permitted set only: every write stores one more than a value some read returned, so the total is at least 1
        // and at most 20,000. Whether updates are lost on a given run is not asserted.
        int total = counter.get();
        reporter.publishEntry("volatile total", Integer.toString(total));
        assertThat(total).isBetween(1, THREADS * INCREMENTS);
    }

    @Test
    @DisplayName("M11 §9 · volatile sets ACC_VOLATILE on the field and leaves count++ a read, an add and a write")
    void javap_showsTheFlagAndTheSameThreeSteps() throws Exception {
        String output = javap("-c", "-p", "-v", "-cp", classesDirectory(), VolatileCounter.class.getName());

        assertThat(output)
                .containsPattern("private volatile int count;\\s+descriptor: I\\s+"
                        + "flags: \\(0x0042\\) ACC_PRIVATE, ACC_VOLATILE");
        String increment = output.substring(output.indexOf("public void increment();"));
        assertThat(increment)
                .containsPattern("(?s)0: aload_0\\s+1: dup\\s+"
                        + "2: getfield\\s+#\\d+\\s+// Field count:I\\s+"
                        + "5: iconst_1\\s+6: iadd\\s+"
                        + "7: putfield\\s+#\\d+\\s+// Field count:I\\s+"
                        + "10: return");
    }

    @Test
    @DisplayName("M11 §9 · a field cannot be both final and volatile")
    void finalVolatile_doesNotCompile() {
        InMemoryCompiler.Result compiled = InMemoryCompiler.compile(Map.of("Config", """
                class Config {
                    private final volatile boolean enabled = true;
                }
                """));

        assertThat(compiled.success()).isFalse();
        assertThat(compiled.errorCodes()).containsExactly("compiler.err.illegal.combination.of.modifiers");
        assertThat(compiled.diagnostics().getFirst().getMessage(Locale.ROOT))
                .isEqualTo("illegal combination of modifiers: final and volatile");
    }

    private static void runTogether(Runnable task) throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            workers.add(Thread.ofPlatform()
                    .name("m11-s09-counter-" + i)
                    .daemon()
                    .start(() -> {
                        try {
                            go.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                        task.run();
                    }));
        }
        go.countDown();
        for (Thread worker : workers) {
            assertThat(worker.join(BOUND)).as("%s ended", worker.getName()).isTrue();
        }
    }

    private static String javap(String... args) {
        ToolProvider javap = ToolProvider.findFirst("javap").orElseThrow();
        StringWriter out = new StringWriter();
        int exit = javap.run(new PrintWriter(out), new PrintWriter(out), args);
        assertThat(exit).as(out.toString()).isZero();
        return out.toString();
    }

    private static String classesDirectory() throws Exception {
        return Path.of(VolatileCounter.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();
    }
}
