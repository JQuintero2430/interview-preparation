package dev.interview.javalanguage.m07.s10;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// jdeps and jdeprscan on compiled classes, before the code ever runs on the new JDK (man pages, JDK 25).
class UpgradeCheckTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("M07 §10 · jdeps --jdk-internals reports sun.misc.Unsafe as a JDK internal API")
    void internalApiUses_reportsUnsafe() throws IOException {
        Path classes = compile("legacy/OffHeap.java", """
                package legacy;
                public class OffHeap {
                    public static int addressSize() throws ReflectiveOperationException {
                        var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
                        field.setAccessible(true);
                        return ((sun.misc.Unsafe) field.get(null)).addressSize();
                    }
                }
                """);

        assertThat(UpgradeCheck.withJdkTools().internalApiUses(classes))
                .containsExactly("legacy.OffHeap -> sun.misc.Unsafe JDK internal API (jdk.unsupported)");
    }

    @Test
    @DisplayName("M07 §10 · jdeps --missing-deps reports a class the running JDK no longer has")
    void missingClasses_reportsJaxb() throws IOException {
        Path classes = compile("legacy/HexCodec.java", """
                package legacy;
                public class HexCodec {
                    public static String hex(byte[] bytes) {
                        return javax.xml.bind.DatatypeConverter.printHexBinary(bytes);
                    }
                }
                """, "--release", "8");

        assertThat(UpgradeCheck.withJdkTools().missingClasses(classes))
                .containsExactly("legacy.HexCodec -> javax.xml.bind.DatatypeConverter not found");
    }

    @Test
    @DisplayName("M07 §10 · code that uses only supported APIs gives no findings")
    void cleanCode_noFindings() throws IOException {
        Path classes = compile("modern/HexCodec.java", """
                package modern;
                public class HexCodec {
                    public static String hex(byte[] bytes) {
                        return java.util.HexFormat.of().withUpperCase().formatHex(bytes);
                    }
                }
                """);
        UpgradeCheck check = UpgradeCheck.withJdkTools();

        assertThat(check.internalApiUses(classes)).isEmpty();
        assertThat(check.missingClasses(classes)).isEmpty();
    }

    @Test
    @DisplayName(
            "M07 §10 · jdeprscan --for-removal lists calls to APIs deprecated for removal (it has no ToolProvider)")
    void jdeprscan_listsForRemovalUses() throws Exception {
        Path classes = compile("legacy/Shutdown.java", """
                package legacy;
                public class Shutdown {
                    public static void halt(Thread t) { t.stop(); }
                    public static void flush() { Runtime.getRuntime().runFinalization(); }
                }
                """);

        assertThat(java.util.spi.ToolProvider.findFirst("jdeprscan")).isEmpty();
        assertThat(jdeprscan("--for-removal", classes.toString()))
                .containsExactlyInAnyOrder(
                        "class legacy/Shutdown uses deprecated method java/lang/Thread::stop()V (forRemoval=true)",
                        "class legacy/Shutdown uses deprecated method java/lang/Runtime::runFinalization()V"
                                + " (forRemoval=true)");
    }

    private Path compile(String file, String source, String... options) throws IOException {
        Path sources = Files.createDirectories(dir.resolve("src"));
        Path classes = Files.createDirectories(dir.resolve("classes"));
        Path path = sources.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, source);
        List<String> args = new ArrayList<>(List.of(options));
        args.addAll(List.of("-nowarn", "-d", classes.toString(), path.toString()));
        int exit = ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new));
        assertThat(exit).as("javac exit code").isZero();
        return classes;
    }

    // jdeprscan has no ToolProvider, so it runs as a process from the same JDK.
    private static List<String> jdeprscan(String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "jdeprscan").toString());
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeAll(List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"));
        Process process = builder.start();
        assertThat(process.waitFor(60, TimeUnit.SECONDS))
                .as("jdeprscan finished")
                .isTrue();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return output.lines().filter(line -> line.startsWith("class ")).toList();
    }
}
