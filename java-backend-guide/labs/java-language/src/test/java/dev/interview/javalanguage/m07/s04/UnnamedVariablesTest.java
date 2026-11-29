package dev.interview.javalanguage.m07.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.tools.Diagnostic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Unnamed variables and patterns (JEP 456): where _ may declare a variable, and that it can never be read.
class UnnamedVariablesTest {

    private static InMemoryCompiler.Result compile(String release, String body) {
        return InMemoryCompiler.compile(Map.of("Use", "class Use { " + body + " }"), "--release", release);
    }

    @Test
    @DisplayName("M07 §4 · unnamed variables in catch, for and lambdas")
    void unnamedVariables_inCatchForAndLambdas() {
        assertThat(UnnamedVariables.countParsable(List.of("1", "x", "42", ""))).isEqualTo(2);
        assertThat(UnnamedVariables.size(Set.of("a", "b", "c"))).isEqualTo(3);
        assertThat(UnnamedVariables.zeroCounters(List.of("ok", "failed")))
                .containsExactlyInAnyOrderEntriesOf(Map.of("ok", 0, "failed", 0));
    }

    @Test
    @DisplayName("M07 §4 · _ may be declared many times in one scope, including try-with-resources and lambdas")
    void unnamedVariables_manyInOneScope() {
        assertThat(compile(
                                "25",
                                "void m() throws Exception { var _ = 1; var _ = \"two\";"
                                        + " try (AutoCloseable _ = () -> { }) { }"
                                        + " java.util.function.BiFunction<Integer, Integer, Integer> f = (_, _) -> 0; }")
                        .success())
                .isTrue();
    }

    @Test
    @DisplayName("M07 §4 · _ cannot be read")
    void underscore_cannotBeRead() {
        assertThat(compile("25", "int m() { var _ = 1; return _; }").errorCodes())
                .containsExactly("compiler.err.use.of.underscore.not.allowed.non.variable");
    }

    @Test
    @DisplayName("M07 §4 · _ is not allowed as a field, a method parameter or a top-level pattern")
    void underscore_notAllowedOutsideLocals() {
        String key = "compiler.err.use.of.underscore.not.allowed.non.variable";

        assertThat(compile("25", "int _ = 1;").errorCodes()).containsExactly(key);
        assertThat(compile("25", "void m(int _) { }").errorCodes()).containsExactly(key);
        assertThat(compile("25", "boolean m(Object o) { return o instanceof _; }")
                        .errorCodes())
                .containsExactly(key);
    }

    @Test
    @DisplayName("M07 §4 · an unnamed local variable needs an initializer")
    void unnamedLocal_needsInitializer() {
        assertThat(compile("25", "void m() { int _; }").errorCodes()).containsExactly("compiler.err.expected");
    }

    @Test
    @DisplayName("M07 §4 · _ as a name: a warning on Java 8, unnamed variables only since Java 22")
    void underscore_history() {
        var java8 = compile("8", "void m() { int _ = 1; }");

        assertThat(java8.success()).isTrue();
        assertThat(java8.diagnostics().stream()
                        .filter(d -> d.getKind() == Diagnostic.Kind.WARNING)
                        .map(Diagnostic::getCode))
                .contains("compiler.warn.underscore.as.identifier");
        assertThat(compile("21", "void m() { int _ = 1; }").errorCodes())
                .containsExactly("compiler.err.feature.not.supported.in.source.plural");
        assertThat(compile("22", "void m() { int _ = 1; }").success()).isTrue();
    }

    @Test
    @DisplayName("M07 §4 · the unnamed pattern _ and var _ match the same values in a record pattern")
    void unnamedPattern_equalsVarUnderscore() throws ReflectiveOperationException {
        // Compiled in memory: the lab's formatter (palantir-java-format 2.102.0) cannot parse a bare _ pattern.
        var result = InMemoryCompiler.compile(
                Map.of(
                        "Use",
                        "public class Use { record Pair(Object left, Object right) {}"
                                + " record Fragile(String value) {"
                                + " public String value() { throw new IllegalStateException(\"accessor failed\"); } }"
                                + " public static Object pair(Object l, Object r) { return new Pair(l, r); }"
                                + " public static Object fragile() { return new Fragile(\"x\"); }"
                                + " public static boolean bare(Object o) { return o instanceof Pair(String _, _); }"
                                + " public static boolean varForm(Object o) { return o instanceof Pair(String _, var _); }"
                                + " public static boolean typed(Object o) { return o instanceof Pair(String _, Integer _); }"
                                + " public static boolean fragileBare(Object o) { return o instanceof Fragile(_); } }"),
                "--release",
                "25");
        Class<?> use = result.load("Use");
        Method pair = use.getMethod("pair", Object.class, Object.class);
        Object withNull = pair.invoke(null, "a", null);
        Object full = pair.invoke(null, "a", 1);

        assertThat(call(use, "bare", withNull)).isTrue();
        assertThat(call(use, "varForm", withNull)).isTrue();
        assertThat(call(use, "bare", full)).isTrue();
        assertThat(call(use, "typed", withNull))
                .as("Integer is not total for Object, so null does not match")
                .isFalse();
        Object fragile = use.getMethod("fragile").invoke(null);
        assertThatThrownBy(() -> call(use, "fragileBare", fragile))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isInstanceOf(MatchException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    private static boolean call(Class<?> use, String method, Object argument) throws ReflectiveOperationException {
        return (boolean) use.getMethod(method, Object.class).invoke(null, argument);
    }
}
