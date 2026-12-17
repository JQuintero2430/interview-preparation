package dev.interview.concurrency.m11.s05;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.spi.ToolProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;

class ReadModifyWriteTest {

    private static final int THREADS = 2;
    private static final int INCREMENTS = 10_000;

    @RepeatedTest(20)
    @DisplayName("M11 §5 · two threads incrementing a plain int 10,000 times each end with at most 20,000")
    void racyCounter_endsWithinThePermittedRange(TestReporter reporter) throws InterruptedException {
        RacyCounter counter = new RacyCounter();

        StartTogether.run(THREADS, () -> {
            for (int i = 0; i < INCREMENTS; i++) {
                counter.increment();
            }
            return null;
        });

        // Permitted set only: every write stores one more than a value the variable held, so no result exceeds the
        // number of increments, and no write stores 0. Whether updates are lost on a given run is not asserted.
        int total = counter.get();
        reporter.publishEntry("racy total", Integer.toString(total));
        assertThat(total).isBetween(1, THREADS * INCREMENTS);
    }

    @RepeatedTest(20)
    @DisplayName("M11 §5 · the same counter under synchronized always ends at 20,000")
    void synchronizedCounter_neverLosesAnUpdate() throws InterruptedException {
        SynchronizedCounter counter = new SynchronizedCounter();

        StartTogether.run(THREADS, () -> {
            for (int i = 0; i < INCREMENTS; i++) {
                counter.increment();
            }
            return null;
        });

        assertThat(counter.get()).isEqualTo(THREADS * INCREMENTS);
    }

    @Test
    @DisplayName("M11 §5 · count++ compiles to a read, an add and a write")
    void increment_isThreeBytecodeSteps() throws Exception {
        String output = javap("-c", "-p", "-cp", classesDirectory(), RacyCounter.class.getName());

        String increment = output.substring(output.indexOf("public void increment();"));
        assertThat(increment)
                .containsPattern("(?s)0: aload_0\\s+1: dup\\s+"
                        + "2: getfield\\s+#\\d+\\s+// Field count:I\\s+"
                        + "5: iconst_1\\s+6: iadd\\s+"
                        + "7: putfield\\s+#\\d+\\s+// Field count:I\\s+"
                        + "10: return");
    }

    private static String javap(String... args) {
        ToolProvider javap = ToolProvider.findFirst("javap").orElseThrow();
        StringWriter out = new StringWriter();
        int exit = javap.run(new PrintWriter(out), new PrintWriter(out), args);
        assertThat(exit).as(out.toString()).isZero();
        return out.toString();
    }

    private static String classesDirectory() throws Exception {
        return Path.of(RacyCounter.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();
    }
}
