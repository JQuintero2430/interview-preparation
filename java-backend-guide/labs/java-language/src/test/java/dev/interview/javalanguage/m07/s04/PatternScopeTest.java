package dev.interview.javalanguage.m07.s04;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import dev.interview.javalanguage.m05.support.ClassFileView;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Type patterns with instanceof (JEP 394) and flow scoping (JLS 25 §6.3.1, §6.3.2), asserted by diagnostic keys.
class PatternScopeTest {

    private static InMemoryCompiler.Result compile(String release, String body) {
        return InMemoryCompiler.compile(Map.of("Use", "class Use { " + body + " }"), "--release", release);
    }

    private static InMemoryCompiler.Result compile(String body) {
        return compile("25", body);
    }

    @Test
    @DisplayName("M07 §4 · a binding is in scope after an early return on the negated test")
    void binding_inScopeAfterEarlyReturn() {
        assertThat(PayloadChecks.textLength("  hello ")).isEqualTo(5);
        assertThat(PayloadChecks.textLength(42)).isZero();
        assertThat(compile("int m(Object o) { if (!(o instanceof String s)) { return 0; } return s.length(); }")
                        .success())
                .isTrue();
    }

    @Test
    @DisplayName("M07 §4 · a binding is not in scope after ||")
    void binding_notInScopeAfterOr() {
        assertThat(compile("boolean m(Object o) { return o instanceof String s || s.isEmpty(); }")
                        .errorCodes())
                .containsExactly("compiler.err.cant.resolve.location");
        assertThat(compile("boolean m(Object o) { return !(o instanceof String s) || s.isEmpty(); }")
                        .success())
                .as("on the right of || the left side was false, so the negated match succeeded")
                .isTrue();
    }

    @Test
    @DisplayName("M07 §4 · a binding is in scope on the right of && and in the true branch only")
    void binding_inScopeOnRightOfAndAndInTrueBranch() {
        assertThat(PayloadChecks.isLongText("a payload longer than twenty")).isTrue();
        assertThat(PayloadChecks.isLongText("short")).isFalse();
        assertThat(PayloadChecks.isLongText(List.of())).isFalse();
        assertThat(compile(
                                "int m(Object o) { if (o instanceof String s) { return s.length(); } else { return s.length(); } }")
                        .errorCodes())
                .containsExactly("compiler.err.cant.resolve.location");
        assertThat(compile("int m(Object o) { if (o instanceof String s) { } return s.length(); }")
                        .errorCodes())
                .containsExactly("compiler.err.cant.resolve.location");
        assertThat(compile("int m(Object o) { return o instanceof String s ? s.length() : 0; }")
                        .success())
                .isTrue();
    }

    @Test
    @DisplayName("M07 §4 · a binding is in scope after a loop on the negated test, unless the loop can break")
    void binding_afterLoop() {
        assertThat(compile("int m(Object o) { while (!(o instanceof String s)) { o = String.valueOf(o); }"
                                + " return s.length(); }")
                        .success())
                .isTrue();
        assertThat(compile("int m(Object o) { while (!(o instanceof String s)) { if (o == null) break;"
                                + " o = String.valueOf(o); } return s.length(); }")
                        .errorCodes())
                .containsExactly("compiler.err.cant.resolve.location");
    }

    @Test
    @DisplayName("M07 §4 · a binding may shadow a field but not a local variable")
    void binding_shadowsFieldNotLocal() {
        assertThat(compile("String s; int m(Object o) { if (o instanceof String s) { return s.length(); }"
                                + " return s == null ? -1 : 0; }")
                        .success())
                .isTrue();
        assertThat(compile("void m(Object o) { String s = \"\"; if (o instanceof String s) { } }")
                        .errorCodes())
                .containsExactly("compiler.err.already.defined");
    }

    @Test
    @DisplayName("M07 §4 · a binding is assignable unless declared final")
    void binding_assignableUnlessFinal() {
        assertThat(compile(
                                "String m(Object o) { if (o instanceof String s) { s = s.strip(); return s; } return \"\"; }")
                        .success())
                .isTrue();
        assertThat(compile("void m(Object o) { if (o instanceof final String s) { s = \"x\"; } }")
                        .errorCodes())
                .containsExactly("compiler.err.cant.assign.val.to.var");
    }

    @Test
    @DisplayName("M07 §4 · the same binding name on both sides of && does not compile")
    void sameBinding_onBothSides() {
        assertThat(compile("void m(Object a, Object b) { if (a instanceof String s && b instanceof String s) { } }")
                        .errorCodes())
                .containsExactly("compiler.err.match.binding.exists");
        assertThat(compile("int m(Object a, Object b) { if (a instanceof String s) { return s.length(); }"
                                + " if (b instanceof String s) { return s.length(); } return 0; }")
                        .success())
                .as("flow scoping lets the next statement reuse the name")
                .isTrue();
    }

    @Test
    @DisplayName("M07 §4 · instanceof with null is false and binds nothing")
    void instanceofNull_isFalse() {
        Object payload = null;

        assertThat(payload instanceof String).isFalse();
        assertThat(payload instanceof String s && s.isEmpty()).isFalse();
        assertThat(PayloadChecks.textLength(null)).isZero();
        assertThat(PayloadChecks.isLongText(null)).isFalse();
    }

    @Test
    @DisplayName("M07 §4 · an instanceof that can never be true does not compile")
    void impossibleTest_doesNotCompile() {
        assertThat(compile("boolean m(Integer o) { return o instanceof String s; }")
                        .errorCodes())
                .containsExactly("compiler.err.prob.found.req");
        assertThat(compile(
                                "boolean m(java.util.List<Integer> x) { return x instanceof java.util.ArrayList<String> a; }")
                        .errorCodes())
                .containsExactly("compiler.err.prob.found.req");
        assertThat(compile(
                                "boolean m(java.util.List<Integer> x) { return x instanceof java.util.ArrayList<Integer> a; }")
                        .success())
                .as("a parameterized type is allowed when the cast is checked")
                .isTrue();
    }

    @Test
    @DisplayName("M07 §4 · an always-true pattern instanceof is an error on Java 17 and compiles since Java 21")
    void unconditionalPattern_allowedSince21() {
        String body = "boolean m(String o) { return o instanceof CharSequence c; }";

        assertThat(compile("17", body).errorCodes())
                .containsExactly("compiler.err.feature.not.supported.in.source.plural");
        assertThat(compile("21", body).success()).isTrue();
        assertThat(compile("25", body).success()).isTrue();
    }

    @Test
    @DisplayName("M07 §4 · var is not allowed in a top-level type pattern")
    void varTopLevel_notAllowed() {
        assertThat(compile("boolean m(Object o) { return o instanceof var x; }").errorCodes())
                .containsExactly("compiler.err.restricted.type.not.allowed.here");
    }

    @Test
    @DisplayName("M07 §4 · a type pattern compiles to the same bytecode as test and cast")
    void typePattern_sameBytecodeAsTestAndCast() {
        var result =
                compile("static int pattern(Object o) { if (o instanceof String s) { return s.length(); } return -1; }"
                        + " static int legacy(Object o) { if (o instanceof String) { String s = (String) o; return s.length(); }"
                        + " return -1; }");
        var view = ClassFileView.of(result.classes().get("Use"));

        assertThat(instructions(view, "pattern")).isEqualTo(instructions(view, "legacy"));
        assertThat(instructions(view, "pattern"))
                .contains("INSTANCEOF java/lang/String", "CHECKCAST java/lang/String")
                .noneMatch(name -> name.startsWith("INVOKEDYNAMIC"));
    }

    static List<String> instructions(ClassFileView view, String method) {
        MethodModel model = view.model().methods().stream()
                .filter(m -> m.methodName().equalsString(method))
                .findFirst()
                .orElseThrow();
        CodeModel code = model.code().orElseThrow();
        return code.elementStream()
                .filter(Instruction.class::isInstance)
                .map(Instruction.class::cast)
                .map(PatternScopeTest::describe)
                .toList();
    }

    private static String describe(Instruction instruction) {
        if (instruction instanceof TypeCheckInstruction check) {
            return check.opcode().name() + " " + check.type().asInternalName();
        }
        if (instruction instanceof InvokeInstruction invoke) {
            return invoke.opcode().name() + " " + invoke.name().stringValue();
        }
        return instruction.opcode().name();
    }
}
