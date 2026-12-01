package dev.interview.javalanguage.m07.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import dev.interview.javalanguage.m01.support.OutputCapture;
import dev.interview.javalanguage.m05.support.ClassFileView;
import dev.interview.javalanguage.m07.support.ModuleWorkspace;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.module.ModuleDescriptor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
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
        List<String> arguments = new ArrayList<>(options);
        arguments.addAll(List.of("-cp", classDir.toString(), "Main"));
        return runJava(arguments);
    }

    // Starts the JDK's java launcher with the given arguments, without the container's echoed option variables.
    private static Launch runJava(List<String> arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(arguments);
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeAll(ECHOED_OPTION_VARIABLES);
        Process process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("java " + arguments + " did not finish in 60 s");
        }
        List<String> lines = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .lines()
                .toList();
        return new Launch(process.exitValue(), lines);
    }

    // Q07.14: one snippet per language feature, keyed by the first LTS release whose javac accepts it.
    private record LtsFeature(String name, int firstLts, Map<String, String> sources) {}

    private static final List<Integer> LTS_RELEASES = List.of(8, 11, 17, 21, 25);

    private static final List<LtsFeature> LTS_FEATURES = List.of(
            new LtsFeature("var", 11, Map.of("V", "class V { int f() { var n = 1; return n; } }")),
            new LtsFeature(
                    "var in lambda parameters",
                    11,
                    Map.of(
                            "L",
                            "import java.util.function.*;"
                                    + " class L { BinaryOperator<Integer> op = (var a, var b) -> a + b; }")),
            new LtsFeature(
                    "switch expression",
                    17,
                    Map.of("S", "class S { int f(int d) { return switch (d) { case 1 -> 10; default -> 0; }; } }")),
            new LtsFeature("text block", 17, Map.of("T", "class T { String s = \"\"\"\n    hi\n    \"\"\"; }")),
            new LtsFeature("record", 17, Map.of("R", "record R(int x) {}")),
            new LtsFeature(
                    "instanceof pattern",
                    17,
                    Map.of("I", "class I { int f(Object o) { return o instanceof String s ? s.length() : 0; } }")),
            new LtsFeature(
                    "sealed interface",
                    17,
                    Map.of("Sh", "sealed interface Sh permits Sq {} final class Sq implements Sh {}")),
            new LtsFeature(
                    "record pattern",
                    21,
                    Map.of(
                            "P",
                            "record Pt(int x, int y) {}"
                                    + " class P { int f(Object o) { return o instanceof Pt(int x, int y) ? x + y : 0; } }")),
            new LtsFeature(
                    "pattern switch",
                    21,
                    Map.of(
                            "W",
                            "class W { String f(Object o) { return switch (o) {"
                                    + " case Integer i -> \"int\"; case null, default -> \"other\"; }; } }")),
            new LtsFeature(
                    "unnamed variable",
                    25,
                    Map.of(
                            "U",
                            "class U { int f(java.util.List<String> l) { int n = 0;"
                                    + " for (String _ : l) n++; return n; } }")),
            new LtsFeature(
                    "module import",
                    25,
                    Map.of("M", "import module java.base; class M { List<String> l = new ArrayList<>(); }")),
            new LtsFeature(
                    "statement before super",
                    25,
                    Map.of(
                            "F",
                            "class B { B(int x) {} } class F extends B {"
                                    + " F(int x) { if (x < 0) throw new IllegalArgumentException(); super(x); } }")),
            new LtsFeature("compact source file", 25, Map.of("C", "void main() { IO.println(\"hi\"); }")));

    // Q07.15: a module import loses to an on-demand import, so List silently becomes java.awt.List.
    private static final String MODULE_IMPORT_LOSES = """
            import module java.base;
            import java.awt.*;
            public class Inventory { List items; }
            """;
    private static final String ON_DEMAND_WINS = """
            import java.util.*;
            import module java.desktop;
            public class Inventory { List items; }
            """;
    private static final String TWO_ON_DEMAND = """
            import java.util.*;
            import java.awt.*;
            public class Inventory { List items; }
            """;

    // Q07.16: one module declaration that uses all six directives; pay.json stands in for a JSON mapper.
    private static final String PAY_CORE_MODULE = """
            module pay.core {
                requires transitive pay.money;
                requires java.net.http;
                exports pay.core.api;
                exports pay.core.spi;
                opens pay.core.model to pay.json;
                uses pay.core.spi.FeeRule;
                provides pay.core.spi.FeeRule with pay.core.internal.FlatFee;
            }
            """;

    // Q07.17: the module the class-path probe Q07_17 reflects on.
    private static final String CATALOG_MODULE = """
            module catalog {
                exports catalog.api;
                opens catalog.model;
            }
            """;

    private static Path codeSource(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    @Test
    @DisplayName("Q07.14 · each feature compiles from its LTS step on, and older releases reject it")
    void q07_14_featuresByLtsStep() {
        for (LtsFeature feature : LTS_FEATURES) {
            for (int release : LTS_RELEASES) {
                var result = InMemoryCompiler.compile(feature.sources(), "--release", String.valueOf(release));
                String context = feature.name() + " with --release " + release;
                if (release >= feature.firstLts()) {
                    assertThat(result.success()).as(context).isTrue();
                } else if (feature.name().equals("unnamed variable") && release == 8) {
                    // In Java 8, _ is still an ordinary identifier: it compiles, with a warning.
                    assertThat(result.success()).as(context).isTrue();
                    assertThat(result.diagnostics())
                            .extracting(Diagnostic::getCode)
                            .contains("compiler.warn.underscore.as.identifier");
                } else if (feature.name().startsWith("var") && release == 8) {
                    // Before Java 10, var is an ordinary identifier, so javac looks for a type named var.
                    assertThat(result.errorCodes()).as(context).contains("compiler.err.cant.resolve.location");
                } else {
                    // Later errors can be parser follow-ups (compiler.err.expected); the first one names the feature.
                    assertThat(result.errorCodes())
                            .as(context)
                            .first()
                            .asString()
                            .startsWith("compiler.err.feature.not.supported.in.source");
                }
            }
        }
    }

    @Test
    @DisplayName("Q07.15 · an on-demand import beats a module import, and two on-demand imports are ambiguous")
    void q07_15_moduleImportRanksBelowOnDemand() throws ReflectiveOperationException {
        var moduleLoses = InMemoryCompiler.compile(Map.of("Inventory", MODULE_IMPORT_LOSES), "--release", "25");
        var onDemandWins = InMemoryCompiler.compile(Map.of("Inventory", ON_DEMAND_WINS), "--release", "25");
        var twoOnDemand = InMemoryCompiler.compile(Map.of("Inventory", TWO_ON_DEMAND), "--release", "25");

        assertThat(moduleLoses.load("Inventory").getDeclaredField("items").getType())
                .isEqualTo(java.awt.List.class);
        assertThat(onDemandWins.load("Inventory").getDeclaredField("items").getType())
                .isEqualTo(List.class);
        assertThat(twoOnDemand.errorCodes()).containsExactly("compiler.err.ref.ambiguous");
    }

    @Test
    @DisplayName("Q07.16 · module-info.class records each directive, with java.base as a mandated requires")
    void q07_16_descriptorRecordsDirectives(@TempDir Path dir) throws Throwable {
        var workspace = new ModuleWorkspace(dir)
                .write("pay.money/module-info.java", "module pay.money { exports pay.money; }")
                .write("pay.money/pay/money/Money.java", "package pay.money; public record Money(long cents) {}")
                .write("pay.json/module-info.java", "module pay.json { }")
                .write("pay.core/module-info.java", PAY_CORE_MODULE)
                .write(
                        "pay.core/pay/core/api/Payments.java",
                        "package pay.core.api; import java.util.ServiceLoader; import pay.core.spi.FeeRule;"
                                + " import pay.money.Money; public class Payments { public static Money fee() {"
                                + " ModuleLayer layer = Payments.class.getModule().getLayer();"
                                + " return new Money(ServiceLoader.load(layer, FeeRule.class).findFirst().orElseThrow().cents()); } }")
                .write(
                        "pay.core/pay/core/spi/FeeRule.java",
                        "package pay.core.spi; public interface FeeRule { long cents(); }")
                .write(
                        "pay.core/pay/core/model/Draft.java",
                        "package pay.core.model; public class Draft { private long cents; }")
                .write(
                        "pay.core/pay/core/internal/FlatFee.java",
                        "package pay.core.internal; public class FlatFee implements pay.core.spi.FeeRule {"
                                + " public long cents() { return 30; } }");
        var compilation = workspace.compileAll("out");
        assertThat(compilation.success()).as(compilation.messages()).isTrue();

        ModuleDescriptor descriptor;
        try (InputStream in = Files.newInputStream(compilation.output().resolve("pay.core/module-info.class"))) {
            descriptor = ModuleDescriptor.read(in);
        }
        Map<String, Set<ModuleDescriptor.Requires.Modifier>> requires = new HashMap<>();
        descriptor.requires().forEach(r -> requires.put(r.name(), r.modifiers()));

        assertThat(requires)
                .containsEntry("java.base", Set.of(ModuleDescriptor.Requires.Modifier.MANDATED))
                .containsEntry("pay.money", Set.of(ModuleDescriptor.Requires.Modifier.TRANSITIVE))
                .containsEntry("java.net.http", Set.of())
                .hasSize(3);
        assertThat(descriptor.exports())
                .map(Object::toString)
                .containsExactlyInAnyOrder("pay.core.api", "pay.core.spi");
        assertThat(descriptor.opens()).map(Object::toString).containsExactly("pay.core.model to [pay.json]");
        assertThat(descriptor.uses()).containsExactly("pay.core.spi.FeeRule");
        assertThat(descriptor.provides())
                .map(Object::toString)
                .containsExactly("pay.core.spi.FeeRule with [pay.core.internal.FlatFee]");
        assertThat(descriptor.packages()).hasSize(4);
        // The provider's package is not exported, and ServiceLoader still instantiates it.
        var layer = workspace.boundLayer(List.of(compilation.output()), "pay.core");
        assertThat(ModuleWorkspace.call(layer, "pay.core", "pay.core.api.Payments", "fee"))
                .hasToString("Money[cents=30]");
    }

    @Test
    @DisplayName("Q07.17 · exports, opens and --add-opens decide which reflective calls work")
    void q07_17_exportsOpensAndAddOpens(@TempDir Path dir) throws Exception {
        var compilation = new ModuleWorkspace(dir)
                .write("catalog/module-info.java", CATALOG_MODULE)
                .write(
                        "catalog/catalog/api/Product.java",
                        "package catalog.api; public class Product { private int priceCents = 1999;"
                                + " public String name() { return \"lamp\"; } }")
                .write(
                        "catalog/catalog/model/Draft.java",
                        "package catalog.model; public class Draft { private String note = \"todo\";"
                                + " public String title() { return \"draft\"; } }")
                .write(
                        "catalog/catalog/internal/PriceTable.java",
                        "package catalog.internal; public class PriceTable { private double vat = 0.19;"
                                + " public static String region() { return \"EU\"; } }")
                .compileAll("mods");
        assertThat(compilation.success()).as(compilation.messages()).isTrue();
        String probeClassPath = codeSource(Q07_17.class).toString();
        String mods = compilation.output().toString();
        String probe = Q07_17.class.getName();

        var plain = runJava(List.of("-p", mods, "--add-modules", "catalog", "-cp", probeClassPath, probe));
        var addOpens = runJava(List.of(
                "-p",
                mods,
                "--add-modules",
                "catalog",
                "--add-opens",
                "catalog/catalog.internal=ALL-UNNAMED",
                "-cp",
                probeClassPath,
                probe));
        var onClassPath = runJava(
                List.of("-cp", compilation.output().resolve("catalog") + File.pathSeparator + probeClassPath, probe));

        assertThat(plain.lines())
                .containsExactly(
                        "Product.name() -> lamp",
                        "Product.priceCents -> InaccessibleObjectException: Unable to make field private int"
                                + " catalog.api.Product.priceCents accessible: module catalog does not"
                                + " \"opens catalog.api\" to unnamed module",
                        "Draft.title() -> draft",
                        "Draft.note -> todo",
                        "PriceTable.region() -> IllegalAccessException: class " + probe
                                + " cannot access class catalog.internal.PriceTable (in module catalog) because"
                                + " module catalog does not export catalog.internal to unnamed module",
                        "PriceTable.vat -> InaccessibleObjectException: Unable to make field private double"
                                + " catalog.internal.PriceTable.vat accessible: module catalog does not"
                                + " \"opens catalog.internal\" to unnamed module");
        assertThat(addOpens.lines())
                .containsExactly(
                        plain.lines().get(0),
                        plain.lines().get(1),
                        "Draft.title() -> draft",
                        "Draft.note -> todo",
                        "PriceTable.region() -> EU",
                        "PriceTable.vat -> 0.19");
        assertThat(onClassPath.lines())
                .containsExactly(
                        "Product.name() -> lamp",
                        "Product.priceCents -> 1999",
                        "Draft.title() -> draft",
                        "Draft.note -> todo",
                        "PriceTable.region() -> EU",
                        "PriceTable.vat -> 0.19");
    }

    @Test
    @DisplayName("Q07.18 · class path: the first JAR wins; module path: the split package stops the JVM")
    void q07_18_classPathVersusModulePath(@TempDir Path dir) throws Exception {
        var workspace = new ModuleWorkspace(dir);
        Path v1 = versionJar(workspace, "legacy-utils-1.0.jar", "utils-1");
        Path v2 = versionJar(workspace, "shared-utils-2.0.jar", "utils-2");
        String probe = codeSource(Q07_18.class).toString();
        String main = Q07_18.class.getName();
        String sep = File.pathSeparator;

        var v1First = runJava(List.of("-cp", v1 + sep + v2 + sep + probe, main));
        var v2First = runJava(List.of("-cp", v2 + sep + v1 + sep + probe, main));
        var bothOnModulePath =
                runJava(List.of("-p", v1 + sep + v2, "--add-modules", "ALL-MODULE-PATH", "-cp", probe, main));
        var moduleAndClassPath =
                runJava(List.of("-p", v1.toString(), "--add-modules", "legacy.utils", "-cp", probe + sep + v2, main));

        assertThat(v1First.lines()).containsExactly("utils-1 from the unnamed module");
        assertThat(v2First.lines()).containsExactly("utils-2 from the unnamed module");
        assertThat(bothOnModulePath.exitCode()).isEqualTo(1);
        assertThat(bothOnModulePath.lines())
                .contains("Error occurred during initialization of boot layer")
                .anySatisfy(line -> assertThat(line)
                        .startsWith("java.lang.module.ResolutionException: Module ")
                        .contains("legacy.utils", "shared.utils", "package shared.util"));
        assertThat(moduleAndClassPath.lines()).containsExactly("utils-1 from module legacy.utils");
    }

    private static Path versionJar(ModuleWorkspace workspace, String fileName, String id) {
        var compiled = InMemoryCompiler.compile(
                Map.of(
                        "shared/util/Version",
                        "package shared.util; public class Version { public static String id() { return \"" + id
                                + "\"; } }"),
                "--release",
                "25");
        assertThat(compiled.success()).isTrue();
        return workspace.jar(
                fileName,
                Map.of(),
                Map.of("shared/util/Version.class", compiled.classes().get("shared.util.Version")));
    }

    // Q07.20: a loopback server whose /status handler never answers until the gate opens.
    private static HttpServer hangingServer(CountDownLatch gate) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/status", exchange -> {
            try {
                gate.await();
                exchange.sendResponseHeaders(200, -1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        return server;
    }

    private static URI statusUri(HttpServer server) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/status");
    }

    private static boolean waitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10);
        }
        return false;
    }

    private static boolean blockedInHttpClientSend(Thread thread) {
        return thread.getState() == Thread.State.WAITING
                && Arrays.stream(thread.getStackTrace())
                        .anyMatch(frame -> frame.getClassName().equals("jdk.internal.net.http.HttpClientImpl")
                                && frame.getMethodName().equals("send"));
    }

    @Test
    @DisplayName("Q07.20 · without a request timeout, a fixed-rate poller blocked in send never runs again")
    void q07_20_pollerWithoutTimeoutStops() throws Exception {
        var gate = new CountDownLatch(1);
        HttpServer server = hangingServer(gate);
        var runs = new AtomicInteger();
        var worker = new AtomicReference<Thread>();
        ScheduledExecutorService poller = Executors.newScheduledThreadPool(4);
        HttpClient client =
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        try {
            HttpRequest request = HttpRequest.newBuilder(statusUri(server)).build();
            ScheduledFuture<?> schedule = poller.scheduleAtFixedRate(
                    () -> {
                        runs.incrementAndGet();
                        worker.set(Thread.currentThread());
                        try {
                            client.send(request, HttpResponse.BodyHandlers.discarding());
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    },
                    0,
                    20,
                    TimeUnit.MILLISECONDS);

            assertThat(waitUntil(() -> worker.get() != null && blockedInHttpClientSend(worker.get())))
                    .isTrue();
            Thread.sleep(300);
            // Invariant, not timing: while the first run is blocked, no other run may start.
            assertThat(runs.get()).isEqualTo(1);
            assertThat(schedule.isDone()).isFalse();
        } finally {
            // Open the gate first: close() waits for requests in flight to finish.
            gate.countDown();
            poller.shutdownNow();
            client.close();
            server.stop(0);
        }
    }

    @Test
    @DisplayName("Q07.20 · with a request timeout, each hung call fails with HttpTimeoutException and polling goes on")
    void q07_20_pollerWithTimeoutContinues() throws Exception {
        var gate = new CountDownLatch(1);
        HttpServer server = hangingServer(gate);
        var failures = new CopyOnWriteArrayList<Class<?>>();
        ScheduledExecutorService poller = Executors.newScheduledThreadPool(4);
        HttpClient client = HttpClient.newHttpClient();
        try {
            HttpRequest request = HttpRequest.newBuilder(statusUri(server))
                    .timeout(Duration.ofMillis(100))
                    .build();
            poller.scheduleAtFixedRate(
                    () -> {
                        try {
                            client.send(request, HttpResponse.BodyHandlers.discarding());
                        } catch (IOException e) {
                            failures.add(e.getClass());
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    },
                    0,
                    20,
                    TimeUnit.MILLISECONDS);

            assertThat(waitUntil(() -> failures.size() >= 3)).isTrue();
            assertThat(failures).allMatch(type -> type == HttpTimeoutException.class);
        } finally {
            gate.countDown();
            poller.shutdownNow();
            client.close();
            server.stop(0);
        }
    }

    @Test
    @DisplayName("Q07.20 · an exception thrown by a fixed-rate task silently suppresses every later run")
    void q07_20_exceptionSuppressesLaterRuns() throws Exception {
        var runs = new AtomicInteger();
        ScheduledExecutorService poller = Executors.newScheduledThreadPool(1);
        try {
            ScheduledFuture<?> schedule = poller.scheduleAtFixedRate(
                    () -> {
                        runs.incrementAndGet();
                        throw new IllegalStateException("unexpected body");
                    },
                    0,
                    20,
                    TimeUnit.MILLISECONDS);

            assertThat(waitUntil(schedule::isDone)).isTrue();
            Thread.sleep(200);
            assertThat(runs.get()).isEqualTo(1);
            assertThatThrownBy(schedule::get)
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("unexpected body");
        } finally {
            poller.shutdownNow();
        }
    }
}
