package dev.interview.jvm.m08.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.support.InMemoryCompiler;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.reflect.AccessFlag;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// JVMS §6.5: five invoke instructions. Which one javac emits depends on how the call is written, not on the
// method that finally runs.
class InvokeInstructionsTest {

    private static final String SELF = "dev/interview/jvm/m08/s06/CallSites";
    private static final String BASE = "dev/interview/jvm/m08/s06/CallSitesBase";

    private static final String PRIVATE_CALL = """
            class Counter {
                int next() { return step(); }
                private int step() { return 1; }
            }
            """;

    private final ClassModel callSites = Bytecode.of(CallSites.class);

    @Test
    @DisplayName("M08 §6 · each call site compiles to the expected invoke instruction")
    void eachCallSite_compilesToItsInstruction() {
        assertThat(Bytecode.invokes(callSites, "create")).containsExactly("invokespecial " + SELF + ".<init>()V");
        assertThat(Bytecode.invokes(callSites, "<init>")).containsExactly("invokespecial " + BASE + ".<init>()V");
        assertThat(Bytecode.invokes(callSites, "staticCall"))
                .containsExactly("invokestatic java/lang/String.valueOf(I)Ljava/lang/String;");
        assertThat(Bytecode.invokes(callSites, "virtualCall"))
                .containsExactly("invokevirtual java/util/ArrayList.size()I");
        assertThat(Bytecode.invokes(callSites, "interfaceCall"))
                .containsExactly("invokeinterface java/util/List.size()I");
        assertThat(Bytecode.invokes(callSites, "superCall"))
                .containsExactly("invokespecial " + BASE + ".describe()Ljava/lang/String;");
    }

    @Test
    @DisplayName("M08 §6 · javac 25 calls a private method of the same class with invokevirtual (nestmates, JEP 181)")
    void privateMethod_usesInvokevirtual() {
        assertThat(Bytecode.invokes(callSites, "privateCall")).containsExactly("invokevirtual " + SELF + ".secret()I");
    }

    @Test
    @DisplayName("M08 §6 · compiled for Java 10, before nestmates, the same private call uses invokespecial")
    void privateMethod_beforeNestmates_usesInvokespecial() {
        var compiled = InMemoryCompiler.compile(Map.of("Counter", PRIVATE_CALL), "--release", "10");
        assertThat(compiled.success()).as("%s", compiled.diagnostics()).isTrue();
        var current = InMemoryCompiler.compile(Map.of("Counter", PRIVATE_CALL));

        assertThat(Bytecode.invokes(Bytecode.of(compiled.classes().get("Counter")), "next"))
                .containsExactly("invokespecial Counter.step()I");
        assertThat(Bytecode.invokes(Bytecode.of(current.classes().get("Counter")), "next"))
                .containsExactly("invokevirtual Counter.step()I");
    }

    @Test
    @DisplayName("M08 §6 · a method whose bytecode would exceed 65535 bytes does not compile: code too large")
    void hugeMethod_doesNotCompile() {
        String values = IntStream.range(0, 20_000).mapToObj(Integer::toString).collect(Collectors.joining(", "));
        String table = "class Table { static final int[] VALUES = { " + values + " }; }";

        var compiled = InMemoryCompiler.compile(Map.of("Table", table));

        assertThat(compiled.success()).isFalse();
        assertThat(compiled.errorCodes()).containsExactly("compiler.err.limit.code");
    }

    @Test
    @DisplayName("M08 §6 · a lambda, a string concatenation and a pattern switch each compile to invokedynamic")
    void lambdaConcatAndSwitch_useInvokedynamic() {
        assertThat(Bytecode.invokes(callSites, "parser"))
                .containsExactly("invokedynamic get via LambdaMetafactory.metafactory");
        assertThat(Bytecode.invokes(callSites, "concat"))
                .containsExactly(
                        "invokedynamic makeConcatWithConstants via StringConcatFactory.makeConcatWithConstants");
        assertThat(Bytecode.invokes(callSites, "sizeOf"))
                .contains("invokedynamic typeSwitch via SwitchBootstraps.typeSwitch");
    }

    @Test
    @DisplayName("M08 §6 · a lambda body is a private static synthetic method that appears in stack traces")
    void lambdaBody_isASyntheticMethodInStackTraces() {
        MethodModel body = Bytecode.method(callSites, "lambda$parser$0");

        assertThat(body.flags().flags()).contains(AccessFlag.PRIVATE, AccessFlag.STATIC, AccessFlag.SYNTHETIC);
        assertThat(body.methodTypeSymbol().descriptorString()).isEqualTo("(Ljava/lang/String;)Ljava/lang/Integer;");
        assertThatThrownBy(() -> new CallSites().parser("12x").get())
                .isInstanceOf(NumberFormatException.class)
                .satisfies(e -> assertThat(Arrays.stream(e.getStackTrace()).map(StackTraceElement::getMethodName))
                        .contains("lambda$parser$0"));
    }
}
