package dev.interview.javalanguage.m07.outputs;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import dev.interview.javalanguage.m01.support.OutputCapture;
import dev.interview.javalanguage.m05.support.ClassFileView;
import dev.interview.javalanguage.m07.support.ModuleWorkspace;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.tools.Diagnostic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// The printed lines, launcher messages and diagnostic keys are the claims the guide makes, so they stay literal.
class Q07OutputsTest {

    private static final List<String> ECHOED_OPTION_VARIABLES =
            List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS");

    // Q07.02: primitive type patterns are a preview feature in Java 25 (JEP 507), used only as a specimen.
    private static final String PREVIEW_MAIN = """
            public class Main {
                static String size(int value) {
                    return switch (value) {
                        case byte b -> "byte " + b;
                        case int i -> "int " + i;
                    };
                }

                public static void main(String[] args) {
                    System.out.println(size(100) + ", " + size(300));
                }
            }
            """;

    // Q07.03: string templates were a preview in Java 21 and 22 and were removed in 23 (JEP 465).
    private static final String STRING_TEMPLATE = """
            public class Greeting {
                static String greet(String name) {
                    return STR."Hello \\{name}";
                }
            }
            """;

    // Q07.03: unnamed variables were a preview in Java 21 (JEP 443) and are final since 22 (JEP 456).
    private static final String UNNAMED_VARIABLE = """
            import java.util.Map;
            public class Counter {
                static int count(Map<String, Integer> totals) {
                    int n = 0;
                    for (var _ : totals.keySet()) {
                        n++;
                    }
                    return n;
                }
            }
            """;

    private static final String VAR_DECLARATION = """
            import java.util.ArrayList;
            class Basket {
                int size() {
                    var items = new ArrayList<String>();
                    items.add("apple");
                    return items.size();
                }
            }
            """;

    private static final String EXPLICIT_DECLARATION = """
            import java.util.ArrayList;
            class Basket {
                int size() {
                    ArrayList<String> items = new ArrayList<String>();
                    items.add("apple");
                    return items.size();
                }
            }
            """;

    private static final String WEIGHT_MISSING_HIGH = """
            class Weights {
                enum Level { LOW, MEDIUM, HIGH }
                static int weight(Level level) {
                    return switch (level) {
                        case LOW -> 1;
                        case MEDIUM -> 5;
                    };
                }
            }
            """;

    private static final String LONG_SELECTOR = """
            class Codes {
                static String label(long code) {
                    return switch (code) {
                        case 1 -> "one";
                        default -> "other";
                    };
                }
            }
            """;

    private static final String SEALED_RECORD = """
            sealed interface Shape permits Circle {}
            sealed record Circle(double radius) implements Shape {}
            """;

    // Q07.07 hierarchy A: a final class and a record (implicitly final) as the permitted subclasses.
    private static final String HIERARCHY_A = """
            sealed interface Shape permits Circle, Square {}
            final class Circle implements Shape {}
            record Square(double side) implements Shape {}
            """;

    // Q07.07 hierarchy B: Truck is permitted but says neither final, sealed nor non-sealed.
    private static final String HIERARCHY_B = """
            sealed class Vehicle permits Car, Truck {}
            final class Car extends Vehicle {}
            class Truck extends Vehicle {}
            """;

    // Q07.07 hierarchy D: permits omitted, and a local record tries to join the hierarchy.
    private static final String HIERARCHY_D = """
            sealed interface Node {}
            record Leaf(int value) implements Node {}
            record Branch(Node left, Node right) implements Node {}
            class Trees {
                static int sum(Node node) {
                    record Empty() implements Node {}
                    return switch (node) {
                        case Leaf leaf -> leaf.value();
                        case Branch branch -> sum(branch.left()) + sum(branch.right());
                    };
                }
            }
            """;

    // Q07.07 hierarchy E: an enum and a non-sealed interface as the permitted subtypes, and a class two levels
    // below the non-sealed branch.
    private static final String HIERARCHY_E = """
            sealed interface Op permits Basic, Custom {}
            enum Basic implements Op { ADD, SUBTRACT }
            non-sealed interface Custom extends Op { int apply(int a, int b); }
            class Power implements Custom {
                public int apply(int a, int b) { return (int) Math.pow(a, b); }
            }
            class SquaredPower extends Power {}
            public class Calculator {
                public static String describe(Op op) {
                    return switch (op) {
                        case Basic basic -> "basic " + basic;
                        case Custom custom -> "custom " + custom.getClass().getSimpleName();
                    };
                }
                public static String sample() {
                    return describe(Basic.ADD) + " / " + describe(new SquaredPower());
                }
            }
            """;

    private static final String EVENT = "package a; public sealed interface Event permits b.Created, b.Cancelled {}";
    private static final String CREATED = "package b; public record Created(String id) implements a.Event {}";
    private static final String CANCELLED = "package b; public record Cancelled(String id) implements a.Event {}";

    private static InMemoryCompiler.Result compilePreviewMain(String... options) {
        return InMemoryCompiler.compile(Map.of("Main", PREVIEW_MAIN), options);
    }

    @Test
    @DisplayName("Q07.02 · without --enable-preview javac rejects the primitive pattern; with it, javac only notes it")
    void q07_02_javacWithAndWithoutPreview() {
        var without = compilePreviewMain("--release", "25");
        var with = compilePreviewMain("--release", "25", "--enable-preview");

        assertThat(without.errorCodes()).containsExactly("compiler.err.preview.feature.disabled.plural");
        assertThat(without.diagnostics().getFirst().getMessage(Locale.ROOT))
                .isEqualTo("primitive patterns are a preview feature and are disabled by default.\n"
                        + "  (use --enable-preview to enable primitive patterns)");
        assertThat(with.success()).isTrue();
        // The in-memory source's URI path starts with "/"; the command line prints the file name as given.
        assertThat(with.diagnostics().stream()
                        .filter(d -> d.getKind() == Diagnostic.Kind.NOTE)
                        .map(d -> d.getMessage(Locale.ROOT)))
                .satisfiesExactly(
                        first -> assertThat(first).endsWith("Main.java uses preview features of Java SE 25."),
                        second -> assertThat(second).isEqualTo("Recompile with -Xlint:preview for details."));
    }

    @Test
    @DisplayName("Q07.02 · the class file records version 69.65535")
    void q07_02_classFileVersion() {
        var model = ClassFileView.of(compilePreviewMain("--release", "25", "--enable-preview")
                        .classes()
                        .get("Main"))
                .model();

        assertThat(model.majorVersion()).isEqualTo(69);
        assertThat(model.minorVersion()).isEqualTo(65535);
    }

    @Test
    @DisplayName("Q07.02 · java refuses the class without --enable-preview and runs it with the flag")
    void q07_02_launcherWithAndWithoutPreview(@TempDir Path dir) throws IOException, InterruptedException {
        Files.write(
                dir.resolve("Main.class"),
                compilePreviewMain("--release", "25", "--enable-preview")
                        .classes()
                        .get("Main"));

        Launch without = launch(dir, List.of());
        Launch with = launch(dir, List.of("--enable-preview"));
        Launch logged = launch(dir, List.of("--enable-preview", "-Xlog:class+preview"));

        assertThat(without.exitCode()).isEqualTo(1);
        assertThat(without.lines())
                .containsExactly(
                        "Error: LinkageError occurred while loading main class Main",
                        "\tjava.lang.UnsupportedClassVersionError: Preview features are not enabled for Main (class"
                                + " file version 69.65535). Try running with '--enable-preview'");
        assertThat(with.exitCode()).isZero();
        assertThat(with.lines()).containsExactly("byte 100, int 300");
        assertThat(logged.lines())
                .anySatisfy(line -> assertThat(line)
                        .endsWith("Loading class Main that depends on preview features (class file version"
                                + " 69.65535)"));
    }

    @Test
    @DisplayName("Q07.03 · JDK 25 refuses a Java 21 preview class even with --enable-preview")
    void q07_03_olderPreviewClassIsRefused(@TempDir Path dir) throws IOException, InterruptedException {
        byte[] bytes = compilePreviewMain("--release", "25", "--enable-preview")
                .classes()
                .get("Main")
                .clone();
        // Rewrite major_version 69 (Java 25) to 65 (Java 21): the header javac 21 writes for a preview class.
        bytes[7] = 65;
        Files.write(dir.resolve("Main.class"), bytes);

        Launch with = launch(dir, List.of("--enable-preview"));
        Launch without = launch(dir, List.of());

        String refusal = "\tjava.lang.UnsupportedClassVersionError: Main (class file version 65.65535) was compiled"
                + " with preview features that are unsupported. This version of the Java Runtime only recognizes"
                + " preview features for class file version 69.65535";
        assertThat(with.exitCode()).isEqualTo(1);
        assertThat(with.lines()).containsExactly("Error: LinkageError occurred while loading main class Main", refusal);
        assertThat(without.lines()).contains(refusal);
    }

    @Test
    @DisplayName("Q07.03 · on JDK 25 an unnamed variable compiles without flags and a string template does not")
    void q07_03_recompileOnJdk25() {
        var unnamed25 = InMemoryCompiler.compile(Map.of("Counter", UNNAMED_VARIABLE), "--release", "25");
        var unnamed21 = InMemoryCompiler.compile(Map.of("Counter", UNNAMED_VARIABLE), "--release", "21");
        var template = InMemoryCompiler.compile(Map.of("Greeting", STRING_TEMPLATE), "--release", "25");
        var templatePreview =
                InMemoryCompiler.compile(Map.of("Greeting", STRING_TEMPLATE), "--release", "25", "--enable-preview");

        assertThat(unnamed25.success()).isTrue();
        assertThat(ClassFileView.of(unnamed25.classes().get("Counter")).model().minorVersion())
                .isZero();
        assertThat(unnamed21.errorCodes()).containsExactly("compiler.err.feature.not.supported.in.source.plural");
        assertThat(template.errorCodes()).containsExactly("compiler.err.illegal.esc.char");
        assertThat(templatePreview.errorCodes()).containsExactly("compiler.err.illegal.esc.char");
    }

    @Test
    @DisplayName("Q07.04 · var and the explicit type compile to identical class files")
    void q07_04_varLeavesNoTraceInBytecode() {
        for (List<String> options : List.of(List.of("--release", "25"), List.of("--release", "25", "-g"))) {
            String[] flags = options.toArray(String[]::new);
            byte[] inferred = InMemoryCompiler.compile(Map.of("Basket", VAR_DECLARATION), flags)
                    .classes()
                    .get("Basket");
            byte[] explicit = InMemoryCompiler.compile(Map.of("Basket", EXPLICIT_DECLARATION), flags)
                    .classes()
                    .get("Basket");

            assertThat(inferred).as("options %s", options).isEqualTo(explicit);
        }
    }

    @Test
    @DisplayName("Q07.05 · statement and expression forms print the documented lines")
    void q07_05_printsLines() {
        assertThat(OutputCapture.linesOf(() -> Q07_05.main(new String[0])))
                .containsExactly(
                        "one two", "three other", "other", "small THREE other", "[one] low", "high", "11", "-1");
    }

    @Test
    @DisplayName("Q07.05 · the expression missing HIGH does not compile; a long selector is rejected")
    void q07_05_compileErrors() {
        var missing = InMemoryCompiler.compile(Map.of("Weights", WEIGHT_MISSING_HIGH), "--release", "25");
        var longSelector = InMemoryCompiler.compile(Map.of("Codes", LONG_SELECTOR), "--release", "25");

        assertThat(missing.errorCodes()).containsExactly("compiler.err.not.exhaustive");
        assertThat(longSelector.errorCodes())
                .containsExactly(
                        "compiler.err.preview.feature.disabled.plural", "compiler.err.constant.label.not.compatible");
    }

    @Test
    @DisplayName("Q07.06 · a record cannot be declared sealed")
    void q07_06_sealedRecordIsRejected() {
        var result = InMemoryCompiler.compile(Map.of("Shape", SEALED_RECORD), "--release", "25");

        assertThat(result.success()).isFalse();
    }

    @Test
    @DisplayName("Q07.07 · hierarchies A and E compile, B and D do not")
    void q07_07_singleFileHierarchies() throws ReflectiveOperationException {
        var a = InMemoryCompiler.compile(Map.of("Shape", HIERARCHY_A), "--release", "25");
        var b = InMemoryCompiler.compile(Map.of("Vehicle", HIERARCHY_B), "--release", "25");
        var d = InMemoryCompiler.compile(Map.of("Node", HIERARCHY_D), "--release", "25");
        var dWithoutLocal = InMemoryCompiler.compile(
                Map.of("Node", HIERARCHY_D.replace("        record Empty() implements Node {}\n", "")),
                "--release",
                "25");
        var dTopLevel = InMemoryCompiler.compile(
                Map.of(
                        "Node",
                        HIERARCHY_D.replace("        record Empty() implements Node {}\n", "")
                                + "record Empty() implements Node {}\n"),
                "--release",
                "25");
        var e = InMemoryCompiler.compile(Map.of("Calculator", HIERARCHY_E), "--release", "25");

        assertThat(a.success()).isTrue();
        assertThat(b.errorCodes()).containsExactly("compiler.err.non.sealed.sealed.or.final.expected");
        assertThat(d.errorCodes()).containsExactly("compiler.err.local.classes.cant.extend.sealed");
        assertThat(dWithoutLocal.success()).isTrue();
        // Moved to the top level, Empty joins the inferred permits list, so the switch in sum is no longer exhaustive.
        assertThat(dTopLevel.errorCodes()).containsExactly("compiler.err.not.exhaustive");
        assertThat(e.success()).isTrue();
        var nonSealedPower = InMemoryCompiler.compile(
                Map.of(
                        "Calculator",
                        HIERARCHY_E.replace("class Power implements", "non-sealed class Power implements")),
                "--release",
                "25");
        assertThat(nonSealedPower.errorCodes()).containsExactly("compiler.err.non.sealed.with.no.sealed.supertype");
        Method sample = e.load("Calculator").getMethod("sample");
        assertThat(sample.invoke(null)).isEqualTo("basic ADD / custom SquaredPower");
    }

    @Test
    @DisplayName("Q07.07 · hierarchy C fails on the class path and compiles in a named module")
    void q07_07_packagesAndModules(@TempDir Path dir) {
        var classPath = InMemoryCompiler.compile(
                Map.of("a/Event", EVENT, "b/Created", CREATED, "b/Cancelled", CANCELLED), "--release", "25");
        var module = new ModuleWorkspace(dir)
                .write("m.events/module-info.java", "module m.events { exports a; exports b; }")
                .write("m.events/a/Event.java", EVENT)
                .write("m.events/b/Created.java", CREATED)
                .write("m.events/b/Cancelled.java", CANCELLED)
                .compileAll("out");

        // One error per permitted record.
        assertThat(classPath.errorCodes())
                .hasSize(2)
                .containsOnly("compiler.err.class.in.unnamed.module.cant.extend.sealed.in.diff.package");
        assertThat(module.success()).as(module.messages()).isTrue();
    }

    private record Launch(int exitCode, List<String> lines) {}

    // ChildJvm (m06) fixes the class path to the test classes; these launches need a directory of their own.
    private static Launch launch(Path classDir, List<String> options) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(options);
        command.addAll(List.of("-cp", classDir.toString(), "Main"));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeAll(ECHOED_OPTION_VARIABLES);
        Process process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("Main did not finish in 60 s");
        }
        List<String> lines = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .lines()
                .toList();
        return new Launch(process.exitValue(), lines);
    }
}
