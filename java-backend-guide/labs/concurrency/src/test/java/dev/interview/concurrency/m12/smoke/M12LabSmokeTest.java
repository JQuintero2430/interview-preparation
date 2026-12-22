package dev.interview.concurrency.m12.smoke;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.InMemoryCompiler;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Proves the module 12 routes work in this lab (M12 plan §1). Section claims are asserted by the section tests.
class M12LabSmokeTest {

    private static final List<String> ECHOED_OPTION_VARIABLES =
            List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS");

    @Test
    @DisplayName("M12 smoke · tryLock from another thread fails while the lock is held and succeeds after unlock")
    void tryLockSeesTheOwner() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();
        boolean[] results = new boolean[2];
        CountDownLatch firstTried = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);

        lock.lock();
        Thread other = Thread.ofPlatform().daemon().start(() -> {
            results[0] = lock.tryLock();
            firstTried.countDown();
            awaitQuietly(released);
            results[1] = lock.tryLock();
            if (results[1]) {
                lock.unlock();
            }
        });
        assertThat(firstTried.await(5, TimeUnit.SECONDS)).isTrue();
        lock.unlock();
        released.countDown();
        other.join(TimeUnit.SECONDS.toMillis(5));

        assertThat(results).containsExactly(false, true);
    }

    @Test
    @DisplayName("M12 smoke · ConcurrentHashMap.merge from four threads counts every increment")
    void mergeCountsEveryIncrement() throws InterruptedException {
        ConcurrentHashMap<String, Integer> counts = new ConcurrentHashMap<>();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            threads.add(Thread.ofPlatform().daemon().start(() -> {
                for (int i = 0; i < 10_000; i++) {
                    counts.merge("hits", 1, Integer::sum);
                }
            }));
        }
        for (Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(10));
        }

        assertThat(counts).containsExactly(Map.entry("hits", 40_000));
    }

    @Test
    @DisplayName("M12 smoke · a child JVM pads @Contended fields only with -XX:-RestrictContended")
    void contendedPaddingNeedsTheFlag(@TempDir Path classes) throws Exception {
        InMemoryCompiler.Result compiled = InMemoryCompiler.compile(
                Map.of("FieldOffsets", FIELD_OFFSETS_SOURCE),
                "--add-exports",
                "java.base/jdk.internal.misc=ALL-UNNAMED",
                "--add-exports",
                "java.base/jdk.internal.vm.annotation=ALL-UNNAMED");
        assertThat(compiled.success()).as(compiled.diagnostics().toString()).isTrue();
        for (Map.Entry<String, byte[]> entry : compiled.classes().entrySet()) {
            Files.write(classes.resolve(entry.getKey() + ".class"), entry.getValue());
        }

        List<String> restricted = runFieldOffsets(classes, List.of());
        List<String> unrestricted = runFieldOffsets(classes, List.of("-XX:-RestrictContended"));

        // Restricted (the default): the annotation is ignored outside the JDK, so b sits 8 bytes after a.
        assertThat(gap(restricted)).isEqualTo(8);
        // Unrestricted: padding of ContendedPaddingWidth (128 bytes by default) separates the two fields.
        assertThat(gap(unrestricted)).isGreaterThanOrEqualTo(128);
    }

    private static final String FIELD_OFFSETS_SOURCE = """
            public class FieldOffsets {
                static final class Padded {
                    @jdk.internal.vm.annotation.Contended volatile long a;
                    @jdk.internal.vm.annotation.Contended volatile long b;
                }

                public static void main(String[] args) throws Exception {
                    jdk.internal.misc.Unsafe unsafe = jdk.internal.misc.Unsafe.getUnsafe();
                    System.out.println(unsafe.objectFieldOffset(Padded.class.getDeclaredField("a")));
                    System.out.println(unsafe.objectFieldOffset(Padded.class.getDeclaredField("b")));
                }
            }
            """;

    private static long gap(List<String> offsets) {
        return Math.abs(Long.parseLong(offsets.get(1)) - Long.parseLong(offsets.get(0)));
    }

    // Own launch: ChildJvm puts only the test class path on the child's class path, and these classes live in a
    // temporary directory.
    private static List<String> runFieldOffsets(Path classes, List<String> flags)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(flags);
        command.addAll(List.of(
                "--add-exports", "java.base/jdk.internal.misc=ALL-UNNAMED", "-cp", classes.toString(), "FieldOffsets"));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeAll(ECHOED_OPTION_VARIABLES);
        Process process = builder.start();
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.exitValue()).as(output).isZero();
        return output.lines().toList();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
