package dev.interview.javalanguage.m07.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class VarRulesTest {

    private static final String CANT_INFER = "compiler.err.cant.infer.local.var.type";
    private static final String NOT_ALLOWED_HERE = "compiler.err.restricted.type.not.allowed.here";

    private static InMemoryCompiler.Result compile(String source) {
        return InMemoryCompiler.compile(Map.of("A", source), "--release", "25");
    }

    private static InMemoryCompiler.Result compileMethodBody(String body) {
        return compile("class A { void m() { " + body + " } }");
    }

    static Stream<Arguments> rejectedDeclarations() {
        return Stream.of(
                Arguments.of("no initializer", "class A { void m() { var x; } }", CANT_INFER),
                Arguments.of("null initializer", "class A { void m() { var x = null; } }", CANT_INFER),
                Arguments.of("array initializer", "class A { void m() { var x = {1, 2}; } }", CANT_INFER),
                Arguments.of("lambda", "class A { void m() { var f = () -> \"hi\"; } }", CANT_INFER),
                Arguments.of("method reference", "class A { void m() { var f = String::length; } }", CANT_INFER),
                Arguments.of("self reference", "class A { void m() { var g = (g = 7); } }", CANT_INFER),
                Arguments.of("field", "class A { var x = 1; }", NOT_ALLOWED_HERE),
                Arguments.of("method parameter", "class A { void m(var x) {} }", NOT_ALLOWED_HERE),
                Arguments.of("return type", "class A { var m() { return 1; } }", NOT_ALLOWED_HERE),
                Arguments.of("catch parameter", "class A { void m() { try { } catch (var e) { } } }", NOT_ALLOWED_HERE),
                Arguments.of(
                        "two declarators",
                        "class A { void m() { var a = 1, b = 2; } }",
                        "compiler.err.restricted.type.not.allowed.compound"),
                Arguments.of(
                        "array brackets",
                        "class A { void m() { var a[] = new int[1]; } }",
                        "compiler.err.restricted.type.not.allowed.array"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedDeclarations")
    @DisplayName(
            "M07 §2 · var is rejected without an initializer, with null, with an array initializer and for a field")
    void var_isRejectedWhereNoTypeCanBeInferred(String label, String source, String expectedKey) {
        var result = compile(source);

        assertThat(result.success()).as(label).isFalse();
        assertThat(result.errorCodes()).as(label).containsExactly(expectedKey);
    }

    @Test
    @DisplayName("M07 §2 · the cannot-infer cases share one key and differ only in the reason javac gives")
    void cannotInferCases_shareOneKeyWithDistinctReasons() {
        List<String> bodies = List.of(
                "var x;",
                "var x = null;",
                "var x = {1, 2};",
                "var f = () -> \"hi\";",
                "var f = String::length;",
                "var g = (g = 7);");

        List<String> messages = bodies.stream()
                .map(VarRulesTest::compileMethodBody)
                .map(result -> result.diagnostics().getFirst())
                .peek(diagnostic -> assertThat(diagnostic.getCode()).isEqualTo(CANT_INFER))
                .map(diagnostic -> diagnostic.getMessage(Locale.ROOT))
                .toList();

        assertThat(messages).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("M07 §2 · var infers an anonymous class type whose extra members are usable")
    void var_infersAnAnonymousClassType() {
        assertThat(RunningTotals.summarize(List.of(1_250, 999, 4_000))).isEqualTo("3 payments, 6249 cents");

        var withObject = compileMethodBody("Object t = new Object() { int count; }; t.count++;");
        var withVar = compileMethodBody("var t = new Object() { int count; }; t.count++;");

        assertThat(withObject.errorCodes()).containsExactly("compiler.err.cant.resolve.location");
        assertThat(withVar.success()).isTrue();
    }

    @Test
    @DisplayName("M07 §2 · var infers int from an integer literal and an intersection type from a cast")
    void var_infersTheStandaloneTypeOfTheInitializer() {
        var flags = 0;
        Object boxed = flags;
        assertThat(boxed).isInstanceOf(Integer.class);

        var narrowing = compileMethodBody("var flags = 0; byte b = flags;");
        var explicitByte = compileMethodBody("byte flags = 0;");
        var intersection = compileMethodBody(
                "var e = (CharSequence & Comparable<String>) \"x\"; int n = e.length() + e.compareTo(\"y\");");

        assertThat(narrowing.errorCodes()).containsExactly("compiler.err.prob.found.req");
        assertThat(explicitByte.success()).isTrue();
        assertThat(intersection.success()).isTrue();
    }

    @Test
    @DisplayName("M07 §2 · var var compiles because var is a contextual keyword, but a class named var does not")
    void var_isAContextualKeyword() {
        var variableNamedVar = compileMethodBody("var var = 1; System.out.println(var);");
        var classNamedVar = compile("class A { class var {} }");

        assertThat(variableNamedVar.success()).isTrue();
        assertThat(classNamedVar.errorCodes()).containsExactly("compiler.err.restricted.type.not.allowed");
    }

    @Test
    @DisplayName("M07 §2 · var in lambda parameters is all or none, and carries annotations")
    void var_inLambdaParameters() {
        String header =
                "import java.util.function.*; @interface NonNull {} class A { BiFunction<String, String, String> f = ";
        var annotated = compile(header + "(@NonNull var x, @NonNull var y) -> x + y; }");
        var mixed = compile(header + "(var x, y) -> x + y; }");

        assertThat(annotated.success()).isTrue();
        assertThat(mixed.errorCodes()).containsExactly("compiler.err.invalid.lambda.parameter.declaration");
    }
}
