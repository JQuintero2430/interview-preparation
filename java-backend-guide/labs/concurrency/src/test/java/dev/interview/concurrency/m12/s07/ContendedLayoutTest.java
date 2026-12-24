package dev.interview.concurrency.m12.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.testsupport.InMemoryCompiler;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Field offsets are HotSpot layout facts on 64-bit platforms with compressed class pointers (M12 plan §1,
// "Platform"). The probe classes are compiled in memory, because @Contended and jdk.internal.misc.Unsafe need
// --add-exports, which maven.compiler.release forbids for test sources, and run in a child JVM with the flags under
// test.
class ContendedLayoutTest {

    private static final List<String> ECHOED_OPTION_VARIABLES =
            List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS");

    private static final String LAYOUT_PROBE_SOURCE = """
            import jdk.internal.vm.annotation.Contended;

            public class LayoutProbe {
                // Two fields in contention group "g", one field in its own anonymous group, one plain field.
                static final class Grouped {
                    @Contended("g") volatile long a;
                    @Contended("g") volatile long b;
                    @Contended volatile long c;
                    volatile long d;
                }

                // A class-level annotation: all fields form one group, isolated as a block.
                @Contended
                static final class WholeClass {
                    volatile long x;
                    volatile long y;
                }

                // Manual padding: seven longs declared between two ints.
                static final class HandPadded {
                    volatile int a;
                    long p1, p2, p3, p4, p5, p6, p7;
                    volatile int b;
                }

                // Prints "width=<ContendedPaddingWidth>", "sharing=1" when classes come from a CDS archive, and one "<field>=<offset>" line per field of the named class.
                public static void main(String[] args) throws Exception {
                    jdk.internal.misc.Unsafe unsafe = jdk.internal.misc.Unsafe.getUnsafe();
                    var hotspot = java.lang.management.ManagementFactory.getPlatformMXBean(
                            com.sun.management.HotSpotDiagnosticMXBean.class);
                    System.out.println("width=" + hotspot.getVMOption("ContendedPaddingWidth").getValue());
                    System.out.println("sharing=" + (System.getProperty("java.vm.info").contains("sharing") ? 1 : 0));
                    Class<?> type = Class.forName(args[0]);
                    for (int i = 1; i < args.length; i++) {
                        System.out.println(args[i] + "=" + unsafe.objectFieldOffset(type.getDeclaredField(args[i])));
                    }
                }
            }
            """;

    private static Path classes;

    @BeforeAll
    static void compileProbe(@TempDir Path directory) throws IOException {
        InMemoryCompiler.Result compiled = InMemoryCompiler.compile(
                Map.of("LayoutProbe", LAYOUT_PROBE_SOURCE),
                "--add-exports",
                "java.base/jdk.internal.misc=ALL-UNNAMED",
                "--add-exports",
                "java.base/jdk.internal.vm.annotation=ALL-UNNAMED");
        assertThat(compiled.success()).as(compiled.diagnostics().toString()).isTrue();
        for (Map.Entry<String, byte[]> entry : compiled.classes().entrySet()) {
            Files.write(directory.resolve(entry.getKey() + ".class"), entry.getValue());
        }
        classes = directory;
    }

    @Test
    @DisplayName("M12 §7 · @Contended pads fields only with -XX:-RestrictContended")
    void paddingNeedsTheFlag() throws Exception {
        assumeSupportedPlatform();

        Map<String, Long> restricted = offsets(List.of(), "LayoutProbe$Grouped", "a", "b", "c", "d");
        Map<String, Long> unrestricted =
                offsets(List.of("-XX:-RestrictContended"), "LayoutProbe$Grouped", "a", "b", "c", "d");
        long width = unrestricted.get("width");

        // Restricted (the default): the annotation on an application class is ignored; four longs, 8 bytes apart.
        assertThat(restricted.get("width")).isEqualTo(128);
        assertThat(restricted.get("b") - restricted.get("a")).isEqualTo(8);
        assertThat(restricted.get("c") - restricted.get("b")).isEqualTo(8);
        assertThat(restricted.get("d") - restricted.get("c")).isEqualTo(8);
        // Unrestricted: a and b share group "g" and stay adjacent; c, in its own group, and the plain d are at least
        // a padding width away from the group.
        assertThat(unrestricted.get("b") - unrestricted.get("a")).isEqualTo(8);
        assertThat(unrestricted.get("c") - (unrestricted.get("b") + 8)).isGreaterThanOrEqualTo(width);
        assertThat(unrestricted.get("a") - (unrestricted.get("d") + 8)).isGreaterThanOrEqualTo(width);
    }

    @Test
    @DisplayName("M12 §7 · a class-level @Contended isolates the whole field block")
    void classLevelAnnotation() throws Exception {
        assumeSupportedPlatform();

        Map<String, Long> unrestricted = offsets(List.of("-XX:-RestrictContended"), "LayoutProbe$WholeClass", "x", "y");

        assertThat(unrestricted.get("y") - unrestricted.get("x")).isEqualTo(8);
        assertThat(unrestricted.get("x")).isGreaterThanOrEqualTo(unrestricted.get("width"));
    }

    @Test
    @DisplayName("M12 §7 · ContendedPaddingWidth changes the padding")
    void paddingWidthFlag() throws Exception {
        assumeSupportedPlatform();

        Map<String, Long> wide = offsets(
                List.of("-XX:-RestrictContended", "-XX:ContendedPaddingWidth=256"),
                "LayoutProbe$Grouped",
                "a",
                "b",
                "c");
        Map<String, Long> standard = offsets(List.of("-XX:-RestrictContended"), "LayoutProbe$Grouped", "a", "b", "c");

        assertThat(wide.get("width")).isEqualTo(256);
        assertThat(wide.get("c") - (wide.get("b") + 8)).isGreaterThanOrEqualTo(256);
        assertThat(wide.get("c") - wide.get("b")).isGreaterThan(standard.get("c") - standard.get("b"));
    }

    @Test
    @DisplayName("M12 §7 · ContendedPaddingWidth must be a multiple of 8, or the JVM does not start")
    void paddingWidthConstraint() throws Exception {
        ProcessResult result =
                run(List.of("-XX:-RestrictContended", "-XX:ContendedPaddingWidth=100"), List.of("LayoutProbe$Grouped"));

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.output())
                .contains("ContendedPaddingWidth (100) must be a multiple of 8")
                .contains("Error: Could not create the Java Virtual Machine.");
    }

    @Test
    @DisplayName("M12 §7 · seven long fields of hand padding left two int fields less than 64 bytes apart")
    void handPaddingIsDefeatedByTheLayout() throws Exception {
        assumeSupportedPlatform();

        Map<String, Long> layout = offsets(List.of(), "LayoutProbe$HandPadded", "a", "p1", "b");

        // HotSpot puts the first int into the 4-byte gap after the 12-byte header, before the longs.
        assertThat(layout.get("a")).isLessThan(layout.get("p1"));
        assertThat(layout.get("b") - layout.get("a")).isLessThan(64);
    }

    @Test
    @DisplayName("M12 §7 · the JDK's own Striped64.Cell is padded by default; the CDS archive keeps that layout")
    void jdkCellIsPadded() throws Exception {
        assumeSupportedPlatform();
        String cell = "java.util.concurrent.atomic.Striped64$Cell";

        Map<String, Long> standard = offsets(List.of(), cell, "value");
        Map<String, Long> disabled = offsets(List.of("-XX:-EnableContended"), cell, "value");
        Map<String, Long> disabledNoArchive = offsets(List.of("-XX:-EnableContended", "-Xshare:off"), cell, "value");

        // java.base is loaded by the boot loader, which RestrictContended trusts: the cell is padded.
        assertThat(standard.get("value")).isGreaterThanOrEqualTo(standard.get("width"));
        // Without the archive, the class is parsed at startup and the flag applies.
        assertThat(disabledNoArchive.get("sharing")).isZero();
        assertThat(disabledNoArchive.get("value")).isLessThan(32);
        // With the default CDS archive, the class keeps the layout it was archived with, flag or not.
        assumeTrue(disabled.get("sharing") == 1, "the default CDS archive is not in use");
        assertThat(disabled.get("value")).isEqualTo(standard.get("value"));
    }

    private static void assumeSupportedPlatform() {
        String arch = System.getProperty("os.arch");
        assumeTrue(arch.equals("amd64") || arch.equals("aarch64"), "field offsets are checked on amd64 and aarch64");
    }

    private static Map<String, Long> offsets(List<String> flags, String type, String... fields)
            throws IOException, InterruptedException {
        List<String> arguments = new ArrayList<>(List.of(type));
        arguments.addAll(List.of(fields));
        ProcessResult result = run(flags, arguments);
        assertThat(result.exitCode()).as(result.output()).isZero();
        Map<String, Long> values = new LinkedHashMap<>();
        for (String line : result.output().lines().toList()) {
            String[] parts = line.split("=", 2);
            values.put(parts[0], Long.parseLong(parts[1]));
        }
        return values;
    }

    // Own launch, as in M12LabSmokeTest: ChildJvm puts only the test class path on the child's class path.
    private static ProcessResult run(List<String> flags, List<String> arguments)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(flags);
        command.addAll(List.of(
                "--add-exports", "java.base/jdk.internal.misc=ALL-UNNAMED", "-cp", classes.toString(), "LayoutProbe"));
        command.addAll(arguments);
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeAll(ECHOED_OPTION_VARIABLES);
        Process process = builder.start();
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new ProcessResult(process.exitValue(), output);
    }

    private record ProcessResult(int exitCode, String output) {}
}
