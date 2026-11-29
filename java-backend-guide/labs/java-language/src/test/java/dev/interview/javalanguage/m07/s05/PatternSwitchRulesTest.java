package dev.interview.javalanguage.m07.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// Compile-time rules of pattern switch (JEP 441; JLS 25 §14.11.1, §14.11.1.1): one source per case, compiled in memory,
// so an attribution error in one case cannot hide a flow error in another.
class PatternSwitchRulesTest {

    private static final String TYPES = """
            sealed interface S permits A, B, C {}
            record A() implements S {}
            record B() implements S {}
            record C() implements S {}
            record Box(S s) {}
            record Pair(S first, S second) {}
            sealed interface Cur permits Coin, Note {}
            enum Coin implements Cur { HEADS, TAILS }
            record Note(int value) implements Cur {}
            """;

    private static InMemoryCompiler.Result compile(String release, String method) {
        return InMemoryCompiler.compile(Map.of("X", "class X { " + TYPES + method + " }"), "--release", release);
    }

    static Stream<Arguments> rejected() {
        return Stream.of(
                Arguments.of(
                        "a subtype after its supertype is dominated",
                        "static int m(Object o) { return switch (o) { case CharSequence cs -> 1;"
                                + " case String s -> 2; default -> 3; }; }",
                        "compiler.err.pattern.dominated"),
                Arguments.of(
                        "a guarded label after the same unguarded pattern is dominated",
                        "static int m(String o) { return switch (o) { case String s -> 1;"
                                + " case String s when s.isEmpty() -> 2; }; }",
                        "compiler.err.pattern.dominated"),
                Arguments.of(
                        "a guard that is the constant true makes the label unconditional",
                        "static int m(Integer o) { return switch (o) { case Integer i when true -> 1;"
                                + " case Integer i -> 2; }; }",
                        "compiler.err.duplicate.unconditional.pattern"),
                Arguments.of(
                        "a constant after an unguarded type pattern of its type is dominated",
                        "static int m(Integer o) { return switch (o) { case Integer i -> 1; case 42 -> 2; }; }",
                        "compiler.err.pattern.dominated"),
                Arguments.of(
                        "default before a pattern label",
                        "static int m(Object o) { return switch (o) { default -> 1; case String s -> 2; }; }",
                        "compiler.err.pattern.dominated"),
                Arguments.of(
                        "case null, default followed by another label",
                        "static int m(Object o) { return switch (o) { case null, default -> 1;"
                                + " case String s -> 2; }; }",
                        "compiler.err.pattern.dominated"),
                Arguments.of(
                        "an unconditional pattern and a default",
                        "static int m(String o) { return switch (o) { case String t -> 1; default -> 2; }; }",
                        "compiler.err.unconditional.pattern.and.default"),
                Arguments.of(
                        "a pattern switch expression that does not cover Object",
                        "static int m(Object o) { return switch (o) { case String s -> 1; }; }",
                        "compiler.err.not.exhaustive"),
                Arguments.of(
                        "a pattern switch statement that does not cover Object",
                        "static void m(Object o) { switch (o) { case String s -> {} } }",
                        "compiler.err.not.exhaustive.statement"),
                Arguments.of(
                        "a sealed switch that misses one permitted record",
                        "static int m(S s) { return switch (s) { case A a -> 1; case B b -> 2; }; }",
                        "compiler.err.not.exhaustive"),
                Arguments.of(
                        "record patterns that pair equal components only",
                        "static int m(Pair p) { return switch (p) { case Pair(A a, A b) -> 1;"
                                + " case Pair(B a, B b) -> 2; case Pair(C a, C b) -> 3; }; }",
                        "compiler.err.not.exhaustive"),
                Arguments.of(
                        "a guard that is the constant false",
                        "static int m(Object o) { return switch (o) { case String s when false -> 1;"
                                + " default -> 2; }; }",
                        "compiler.err.guard.has.constant.expression.false"),
                Arguments.of(
                        "a guard that reads a local that is not effectively final",
                        "static int m(Object o) { int n = 0; n++; return switch (o) {"
                                + " case String s when s.length() > n -> 1; default -> 2; }; }",
                        "compiler.err.cant.ref.non.effectively.final.var"),
                Arguments.of(
                        "an unqualified enum constant when the selector is the sealed interface",
                        "static int m(Cur c) { return switch (c) { case Coin.HEADS -> 1; case TAILS -> 2;"
                                + " case Note n -> 3; }; }",
                        "compiler.err.cant.resolve.location"),
                Arguments.of(
                        "two patterns that declare variables in one label",
                        "static int m(Object o) { return switch (o) { case Integer i, String s -> 1;"
                                + " default -> 2; }; }",
                        "compiler.err.flows.through.from.pattern"),
                Arguments.of(
                        "falling through into a label that declares a pattern variable",
                        "static void m(Object o) { switch (o) { case String s: System.out.println(s);"
                                + " case Integer i: System.out.println(i); default: } }",
                        "compiler.err.flows.through.to.pattern"),
                Arguments.of(
                        "case null with a primitive selector",
                        "static int m(int v) { return switch (v) { case null -> 1; default -> 2; }; }",
                        "compiler.err.prob.found.req"),
                Arguments.of(
                        "a long selector, which needs the JEP 507 preview",
                        "static int m(long v) { return switch (v) { case 1L -> 1; default -> 2; }; }",
                        "compiler.err.preview.feature.disabled.plural"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejected")
    @DisplayName("M07 §5 · a switch the compiler rejects, with its diagnostic key")
    void rejected(String description, String method, String key) {
        assertThat(compile("25", method).errorCodes()).as(description).containsExactly(key);
    }

    static Stream<Arguments> accepted() {
        return Stream.of(
                Arguments.of(
                        "a guarded label before the same unguarded pattern",
                        "static int m(Integer o) { return switch (o) { case Integer i when i <= 0 -> 1;"
                                + " case Integer i -> 2; }; }"),
                Arguments.of(
                        "a constant after a guarded pattern of its type (JLS 25 checks only unguarded labels)",
                        "static int m(Integer o) { return switch (o) { case Integer i when i > 0 -> 1;"
                                + " case 42 -> 2; default -> 3; }; }"),
                Arguments.of(
                        "constants, then guarded patterns, then the unguarded pattern",
                        "static int m(Integer o) { return switch (o) { case -1, 1 -> 1;"
                                + " case Integer j when j > 0 -> 2; case Integer j -> 3; }; }"),
                Arguments.of(
                        "every permitted type of a sealed interface, without default",
                        "static int m(S s) { return switch (s) { case A a -> 1; case B b -> 2; case C c -> 3; }; }"),
                Arguments.of(
                        "every permitted type and a default as well",
                        "static int m(S s) { return switch (s) { case A a -> 1; case B b -> 2; case C c -> 3;"
                                + " default -> 4; }; }"),
                Arguments.of(
                        "a pattern switch statement over a sealed interface, without default",
                        "static void m(S s) { switch (s) { case A a -> {} case B b -> {} case C c -> {} } }"),
                Arguments.of(
                        "nested record patterns that together cover the component type",
                        "static int m(Box b) { return switch (b) { case Box(A a) -> 1; case Box(B x) -> 2;"
                                + " case Box(C c) -> 3; }; }"),
                Arguments.of(
                        "qualified enum constants and a record type under one sealed interface",
                        "static int m(Cur c) { return switch (c) { case Coin.HEADS -> 1; case Coin.TAILS -> 2;"
                                + " case Note n -> 3; }; }"),
                Arguments.of(
                        "several unnamed patterns in one label",
                        "static int m(Object o) { return switch (o) { case Integer _, String _ -> 1;"
                                + " default -> 2; }; }"),
                Arguments.of(
                        "falling through into a label that declares no variable",
                        "static void m(Object o) { switch (o) { case String s: System.out.println(s);"
                                + " default: System.out.println(); } }"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    @DisplayName("M07 §5 · a switch the compiler accepts")
    void accepted(String description, String method) {
        var result = compile("25", method);
        assertThat(result.success())
                .as(description + ": " + result.errorCodes())
                .isTrue();
    }

    @Test
    @DisplayName("M07 §5 · pattern switch needs --release 21, unnamed patterns need --release 22")
    void releases() {
        String patternSwitch = "static int m(Object o) { return switch (o) { case String s -> 1; default -> 2; }; }";
        String unnamed = "static int m(Object o) { return switch (o) { case String _ -> 1; default -> 2; }; }";

        assertThat(compile("20", patternSwitch).errorCodes())
                .contains("compiler.err.feature.not.supported.in.source.plural");
        assertThat(compile("21", patternSwitch).success()).isTrue();
        assertThat(compile("21", unnamed).errorCodes()).contains("compiler.err.feature.not.supported.in.source.plural");
        assertThat(compile("22", unnamed).success()).isTrue();
    }
}
