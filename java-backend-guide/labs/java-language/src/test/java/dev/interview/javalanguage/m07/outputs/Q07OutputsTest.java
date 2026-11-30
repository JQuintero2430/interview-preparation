package dev.interview.javalanguage.m07.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import dev.interview.javalanguage.m01.support.OutputCapture;
import dev.interview.javalanguage.m05.support.ClassFileView;
import dev.interview.javalanguage.m07.support.ModuleWorkspace;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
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

    // Q07.08: the switch version with a fourth kind added to the permits list but not to the switch.
    private static final String OUTCOME_SWITCH_WITH_REFUND = """
            sealed interface Outcome permits Approved, Declined, Refunded {}
            record Approved(long cents) implements Outcome {}
            record Declined(String reason) implements Outcome {}
            record Refunded(long cents) implements Outcome {}
            class Status {
                static int httpStatus(Outcome outcome) {
                    return switch (outcome) {
                        case Approved _ -> 200;
                        case Declined _ -> 402;
                    };
                }
            }
            """;
    // Q07.08: the visitor version after visitRefunded was added to the visitor interface.
    private static final String OUTCOME_VISITOR_WITH_REFUND = """
            interface OutcomeVisitor<R> {
                R visitApproved(Approved approved);
                R visitDeclined(Declined declined);
                R visitRefunded(Refunded refunded);
            }
            interface Outcome { <R> R accept(OutcomeVisitor<R> visitor); }
            record Approved(long cents) implements Outcome {
                public <R> R accept(OutcomeVisitor<R> visitor) { return visitor.visitApproved(this); }
            }
            record Declined(String reason) implements Outcome {
                public <R> R accept(OutcomeVisitor<R> visitor) { return visitor.visitDeclined(this); }
            }
            record Refunded(long cents) implements Outcome {
                public <R> R accept(OutcomeVisitor<R> visitor) { return visitor.visitRefunded(this); }
            }
            class HttpStatus implements OutcomeVisitor<Integer> {
                public Integer visitApproved(Approved approved) { return 200; }
                public Integer visitDeclined(Declined declined) { return 402; }
            }
            """;
    // Q07.08: the same kinds under an open (not sealed) interface: no switch without default is exhaustive.
    private static final String OUTCOME_OPEN_HIERARCHY = """
            interface Outcome {}
            record Approved(long cents) implements Outcome {}
            record Declined(String reason) implements Outcome {}
            class Status {
                static int httpStatus(Outcome outcome) {
                    return switch (outcome) {
                        case Approved _ -> 200;
                        case Declined _ -> 402;
                    };
                }
            }
            """;
    private static final String SCOPE_AFTER_OR = """
            class Scope {
                static boolean blank(Object o) { return o instanceof String s || s.isEmpty(); }
            }
            """;
    private static final String SCOPE_AFTER_NEGATED_OR = """
            class Scope {
                static boolean notTextOrEmpty(Object o) { return !(o instanceof String s) || s.isEmpty(); }
            }
            """;
    private static final String GENERIC_TYPE_TEST = """
            import java.util.List;
            class Generic {
                static boolean emptyStrings(Object o) { return o instanceof List<String> l && l.isEmpty(); }
            }
            """;
    // Q07.10: record patterns in an enhanced for header were dropped before JEP 440 became final.
    private static final String RECORD_PATTERN_IN_FOR = """
            import java.util.List;
            record Point(int x, int y) {}
            class Points {
                static int sum(List<Point> points) {
                    int total = 0;
                    for (Point(int x, int y) : points) { total += x + y; }
                    return total;
                }
            }
            """;
    private static final String TOP_LEVEL_UNDERSCORE_CASE = """
            class Any {
                static int one(Object o) { return switch (o) { case _ -> 1; }; }
            }
            """;
    private static final String CONSTANT_ON_OBJECT = """
            class Constants {
                static String answer(Object o) { return switch (o) { case 42 -> "answer"; default -> "other"; }; }
            }
            """;
    private static final Path Q07_11_SOURCE =
            Path.of("src/main/java/dev/interview/javalanguage/m07/outputs/Q07_11.java");
    private static final String Q07_11_NAME = "Q07_11";
    // Q07.12: case null makes a switch statement enhanced, and an enhanced statement must be exhaustive.
    private static final String STATEMENT_WITH_CASE_NULL = """
            class Commands {
                static void run(String command) {
                    switch (command) {
                        case null -> System.out.println("no command");
                        case "start" -> System.out.println("starting");
                    }
                }
            }
            """;
    private static final String STATEMENT_WITHOUT_CASE_NULL = """
            class Commands {
                static void run(String command) {
                    switch (command) {
                        case "start" -> System.out.println("starting");
                    }
                }
            }
            """;
    private static final String RECORD_PATTERNS_COVER_BOX = """
            record Box(Object content) {}
            class Boxes {
                static int kind(Box box) {
                    return switch (box) {
                        case Box(String s) -> 1;
                        case Box(Object o) -> 2;
                    };
                }
            }
            """;
    private static final String GUARD_DOES_NOT_COUNT = """
            class Signs {
                static String sign(Integer n) {
                    return switch (n) {
                        case Integer i when i < 0 -> "negative";
                        case Integer i when i >= 0 -> "non-negative";
                    };
                }
            }
            """;
    // Q07.13: events-api v1 and v2 (v2 permits PartialRefund), and billing-rules compiled against v1 only.
    private static final String EVENT_V1 = "public sealed interface PaymentEvent permits Captured, Refunded {}";
    private static final String EVENT_V2 =
            "public sealed interface PaymentEvent permits Captured, Refunded, PartialRefund {}";
    private static final String CAPTURED = "public record Captured(String id, long cents) implements PaymentEvent {}";
    private static final String REFUNDED = "public record Refunded(String id, long cents) implements PaymentEvent {}";
    private static final String PARTIAL_REFUND =
            "public record PartialRefund(String id, long cents) implements PaymentEvent {}";
    private static final String LEDGER = """
            public class Ledger {
                public static long signedCents(PaymentEvent event) {
                    return switch (event) {
                        case Captured c -> c.cents();
                        case Refunded r -> -r.cents();
                    };
                }
            }
            """;
    private static final String STATUS_V1 = "public enum Status { OK, FAILED }";
    private static final String STATUS_V2 = "public enum Status { OK, FAILED, PENDING }";
    private static final String STATUS_RULES = """
            public class StatusRules {
                public static int httpCode(Status status) {
                    return switch (status) {
                        case OK -> 200;
                        case FAILED -> 500;
                    };
                }
            }
            """;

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

    @Test
    @DisplayName("Q07.08 · the sealed switch and the visitor give the same status; nextStep reads each kind's data")
    void q07_08_switchAndVisitorAgree() {
        List<Q07_08.Outcome> outcomes = List.of(
                new Q07_08.Approved("A1B2", 12_500),
                new Q07_08.Declined(Q07_08.DeclineReason.INSUFFICIENT_FUNDS, false),
                new Q07_08.Declined(Q07_08.DeclineReason.ISSUER_UNAVAILABLE, true),
                new Q07_08.Declined(Q07_08.DeclineReason.SUSPECTED_FRAUD, false),
                new Q07_08.Pending("https://bank.example/3ds", Duration.ofMinutes(10)));

        List<Integer> bySwitch = outcomes.stream().map(Q07_08::httpStatus).toList();
        List<Integer> byVisitor = outcomes.stream()
                .map(Q07OutputsTest::asVisitable)
                .map(Q07_08Visitor::httpStatus)
                .toList();

        assertThat(bySwitch).containsExactly(200, 402, 402, 403, 202).isEqualTo(byVisitor);
        assertThat(outcomes.stream().map(Q07_08::nextStep))
                .containsExactly(
                        "ship: captured 12500 cents, auth A1B2",
                        "ask for another payment method: INSUFFICIENT_FUNDS",
                        "retry later: ISSUER_UNAVAILABLE",
                        "ask for another payment method: SUSPECTED_FRAUD",
                        "redirect to https://bank.example/3ds within 10 min");
    }

    private static Q07_08Visitor.Outcome asVisitable(Q07_08.Outcome outcome) {
        return switch (outcome) {
            case Q07_08.Approved(var code, var cents) -> new Q07_08Visitor.Approved(code, cents);
            case Q07_08.Declined(var reason, var retryable) -> new Q07_08Visitor.Declined(reason, retryable);
            case Q07_08.Pending(var url, var expiresIn) -> new Q07_08Visitor.Pending(url, expiresIn);
        };
    }

    @Test
    @DisplayName("Q07.08 · a new kind breaks the switch and the visitor at compile time, but not an open hierarchy")
    void q07_08_newKindAtCompileTime() {
        var sealedSwitch = InMemoryCompiler.compile(Map.of("Outcome", OUTCOME_SWITCH_WITH_REFUND), "--release", "25");
        var visitor = InMemoryCompiler.compile(Map.of("Outcome", OUTCOME_VISITOR_WITH_REFUND), "--release", "25");
        var open = InMemoryCompiler.compile(Map.of("Outcome", OUTCOME_OPEN_HIERARCHY), "--release", "25");

        assertThat(sealedSwitch.errorCodes()).containsExactly("compiler.err.not.exhaustive");
        assertThat(visitor.errorCodes()).containsExactly("compiler.err.does.not.override.abstract");
        assertThat(open.errorCodes()).containsExactly("compiler.err.not.exhaustive");
    }

    @Test
    @DisplayName("Q07.09 · flow scoping, a shadowed field and null print the documented lines")
    void q07_09_printsLines() {
        assertThat(OutputCapture.linesOf(() -> Q07_09.main(new String[0])))
                .containsExactly(
                        "long text hello",
                        "other, label = field",
                        "other, label = field",
                        "4 0",
                        "[x][]",
                        "positive int 5, not a positive int, not a positive int");
    }

    @Test
    @DisplayName("Q07.09 · the binding is out of scope after || and in scope after a negated ||")
    void q07_09_scopeAcrossOr() {
        var afterOr = InMemoryCompiler.compile(Map.of("Scope", SCOPE_AFTER_OR), "--release", "25");
        var afterNegatedOr = InMemoryCompiler.compile(Map.of("Scope", SCOPE_AFTER_NEGATED_OR), "--release", "25");

        assertThat(afterOr.errorCodes()).containsExactly("compiler.err.cant.resolve.location");
        assertThat(afterNegatedOr.success()).isTrue();
    }

    @Test
    @DisplayName("Q07.09 · an Object cannot be tested against List<String>")
    void q07_09_genericTypeTest() {
        var result = InMemoryCompiler.compile(Map.of("Generic", GENERIC_TYPE_TEST), "--release", "25");

        assertThat(result.errorCodes()).containsExactly("compiler.err.instanceof.reifiable.not.safe");
    }

    @Test
    @DisplayName("Q07.10 · a record pattern in a for header and a top-level _ in a case do not compile")
    void q07_10_patternPlacementRules() {
        var forHeader = InMemoryCompiler.compile(Map.of("Points", RECORD_PATTERN_IN_FOR), "--release", "25");
        var topLevelUnderscore = InMemoryCompiler.compile(Map.of("Any", TOP_LEVEL_UNDERSCORE_CASE), "--release", "25");

        assertThat(forHeader.success()).isFalse();
        assertThat(topLevelUnderscore.errorCodes())
                .containsExactly("compiler.err.use.of.underscore.not.allowed.non.variable");
    }

    @Test
    @DisplayName("Q07.11 · the first applicable label wins and default never takes null")
    void q07_11_printsLines() {
        assertThat(OutputCapture.linesOf(() -> Q07_11.main(new String[0])))
                .containsExactly(
                        "null",
                        "empty string",
                        "string of 3",
                        "char sequence of 2",
                        "big int",
                        "int 7",
                        "other Double",
                        "other Character",
                        "zero, negative, positive 5",
                        "bucket(null): NullPointerException, message null");
    }

    @Test
    @DisplayName("Q07.11 · variants A, B and D do not compile; C compiles and E throws NPE for null")
    void q07_11_variants() throws IOException, ReflectiveOperationException {
        String source = Files.readString(Q07_11_SOURCE);
        String variantA = replaceOnce(source, """
                            case String s when s.isEmpty() -> "empty string";
                            case String s -> "string of " + s.length();
                            case CharSequence cs -> "char sequence of " + cs.length();
                """, """
                            case CharSequence cs -> "char sequence of " + cs.length();
                            case String s when s.isEmpty() -> "empty string";
                            case String s -> "string of " + s.length();
                """);
        String variantB = replaceOnce(source, """
                            case 0 -> "zero";
                            case Integer i when i < 0 -> "negative";
                            case Integer i -> "positive " + i;
                """, """
                            case Integer i when i < 0 -> "negative";
                            case Integer i -> "positive " + i;
                            case 0 -> "zero";
                """);
        String variantC = replaceOnce(source, """
                            case 0 -> "zero";
                            case Integer i when i < 0 -> "negative";
                """, """
                            case Integer i when i < 0 -> "negative";
                            case 0 -> "zero";
                """);
        String variantD =
                replaceOnce(source, "            default -> \"other \" + o.getClass().getSimpleName();\n", "");
        String variantE = replaceOnce(source, "            case null -> \"null\";\n", "");

        assertThat(compileQ07_11(variantA).errorCodes())
                .containsExactly("compiler.err.pattern.dominated", "compiler.err.pattern.dominated");
        assertThat(compileQ07_11(variantB).errorCodes()).containsExactly("compiler.err.pattern.dominated");
        assertThat(compileQ07_11(variantD).errorCodes()).containsExactly("compiler.err.not.exhaustive");

        Class<?> c = compileQ07_11(variantC).load(Q07_11_NAME);
        Method bucket = c.getDeclaredMethod("bucket", Integer.class);
        bucket.setAccessible(true);
        assertThat(List.of(bucket.invoke(null, 0), bucket.invoke(null, -5), bucket.invoke(null, 5)))
                .containsExactly("zero", "negative", "positive 5");

        Class<?> e = compileQ07_11(variantE).load(Q07_11_NAME);
        Method classify = e.getDeclaredMethod("classify", Object.class);
        classify.setAccessible(true);
        assertThat(classify.invoke(null, 3.5)).isEqualTo("other Double");
        assertThatThrownBy(() -> classify.invoke(null, (Object) null))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isExactlyInstanceOf(NullPointerException.class)
                .hasMessage(null)
                .satisfies(npe ->
                        assertThat(npe.getStackTrace()[0].getMethodName()).isEqualTo("requireNonNull"));
    }

    @Test
    @DisplayName("Q07.11 · a constant label is not allowed on an Object selector")
    void q07_11_constantOnObject() {
        var result = InMemoryCompiler.compile(Map.of("Constants", CONSTANT_ON_OBJECT), "--release", "25");

        assertThat(result.errorCodes()).containsExactly("compiler.err.constant.label.not.compatible");
    }

    // The variant moves to the unnamed package: the parent loader would otherwise return the original Q07_11.
    private static InMemoryCompiler.Result compileQ07_11(String source) {
        String unpackaged = replaceOnce(source, "package dev.interview.javalanguage.m07.outputs;", "");
        return InMemoryCompiler.compile(Map.of("Q07_11", unpackaged), "--release", "25");
    }

    private static String replaceOnce(String source, String target, String replacement) {
        assertThat(source).contains(target);
        return source.replace(target, replacement);
    }

    @Test
    @DisplayName("Q07.12 · case null makes a statement enhanced, record patterns combine, guards never count")
    void q07_12_exhaustivenessRules() {
        var withCaseNull = InMemoryCompiler.compile(Map.of("Commands", STATEMENT_WITH_CASE_NULL), "--release", "25");
        var withoutCaseNull =
                InMemoryCompiler.compile(Map.of("Commands", STATEMENT_WITHOUT_CASE_NULL), "--release", "25");
        var boxes = InMemoryCompiler.compile(Map.of("Boxes", RECORD_PATTERNS_COVER_BOX), "--release", "25");
        var guards = InMemoryCompiler.compile(Map.of("Signs", GUARD_DOES_NOT_COUNT), "--release", "25");

        assertThat(withCaseNull.errorCodes()).containsExactly("compiler.err.not.exhaustive.statement");
        assertThat(withoutCaseNull.success()).isTrue();
        assertThat(boxes.success()).isTrue();
        assertThat(guards.errorCodes()).containsExactly("compiler.err.not.exhaustive");
    }

    @Test
    @DisplayName("Q07.13 · billing rules built against v1 throw MatchException without message or cause on v2")
    void q07_13_newSubtypeFromDependency() throws ReflectiveOperationException {
        var rules = InMemoryCompiler.compile(
                Map.of("PaymentEvent", EVENT_V1, "Captured", CAPTURED, "Refunded", REFUNDED, "Ledger", LEDGER),
                "--release",
                "25");
        var eventsV2 = InMemoryCompiler.compile(
                Map.of(
                        "PaymentEvent",
                        EVENT_V2,
                        "Captured",
                        CAPTURED,
                        "Refunded",
                        REFUNDED,
                        "PartialRefund",
                        PARTIAL_REFUND),
                "--release",
                "25");
        Map<String, byte[]> deployed = new HashMap<>(rules.classes());
        deployed.putAll(eventsV2.classes());
        Class<?> ledger = new InMemoryCompiler.Result(true, List.of(), Map.copyOf(deployed)).load("Ledger");
        ClassLoader loader = ledger.getClassLoader();
        Method signedCents = ledger.getMethod("signedCents", loader.loadClass("PaymentEvent"));
        Object captured =
                loader.loadClass("Captured").getDeclaredConstructors()[0].newInstance("c1", 500L);
        Object partial =
                loader.loadClass("PartialRefund").getDeclaredConstructors()[0].newInstance("p1", 200L);

        assertThat(signedCents.invoke(null, captured)).isEqualTo(500L);
        assertThatThrownBy(() -> signedCents.invoke(null, partial))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isExactlyInstanceOf(MatchException.class)
                .hasMessage(null)
                .hasNoCause()
                .satisfies(match ->
                        assertThat(match.getStackTrace()[0].getMethodName()).isEqualTo("signedCents"));

        var recompiled = InMemoryCompiler.compile(
                Map.of(
                        "PaymentEvent",
                        EVENT_V2,
                        "Captured",
                        CAPTURED,
                        "Refunded",
                        REFUNDED,
                        "PartialRefund",
                        PARTIAL_REFUND,
                        "Ledger",
                        LEDGER),
                "--release",
                "25");
        assertThat(recompiled.errorCodes()).containsExactly("compiler.err.not.exhaustive");
    }

    @Test
    @DisplayName(
            "Q07.13 · an enum switch built for release 17 throws IncompatibleClassChangeError, for 21 MatchException")
    void q07_13_newEnumConstantFromDependency() throws ReflectiveOperationException {
        assertThat(newConstantFailure("17")).isExactlyInstanceOf(IncompatibleClassChangeError.class);
        assertThat(newConstantFailure("21")).isExactlyInstanceOf(MatchException.class);
    }

    private static Throwable newConstantFailure(String release) throws ReflectiveOperationException {
        var rules = InMemoryCompiler.compile(
                Map.of("Status", STATUS_V1, "StatusRules", STATUS_RULES), "--release", release);
        var statusV2 = InMemoryCompiler.compile(Map.of("Status", STATUS_V2), "--release", release);
        // Every class of the rules build (StatusRules$1 holds the release 17 switch map), then the new enum.
        Map<String, byte[]> deployed = new HashMap<>(rules.classes());
        deployed.putAll(statusV2.classes());
        Class<?> statusRules = new InMemoryCompiler.Result(true, List.of(), Map.copyOf(deployed)).load("StatusRules");
        Class<?> status = statusRules.getClassLoader().loadClass("Status");
        Method httpCode = statusRules.getMethod("httpCode", status);
        Object pending = status.getField("PENDING").get(null);
        try {
            httpCode.invoke(null, pending);
        } catch (InvocationTargetException e) {
            return e.getCause();
        }
        throw new AssertionError("no failure for PENDING");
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
