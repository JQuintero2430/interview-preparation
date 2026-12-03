package dev.interview.jvm.m08.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.support.ClassFileView;
import dev.interview.jvm.support.InMemoryCompiler;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Linking (JVMS §5.4): verification and resolution happen after loading and may be lazy, and a constant variable
// never needs resolving because javac copies its value into every reader (JLS §13.1).
class LinkingTest {

    private static final String REPORT = """
            public class Report {
                public static String header() {
                    return "header";
                }

                public static String withChart() {
                    return new Chart().render();
                }
            }

            class Chart {
                String render() {
                    return "chart";
                }
            }
            """;
    private static final String CONSTANTS = """
            public class Limits {
                public static final int MAX_ITEMS = 50;
                public static final Integer BOXED_LIMIT = 50;
                public static final int COMPUTED = Integer.parseInt("50");
            }

            class Reader {
                static int max() { return Limits.MAX_ITEMS; }
                static Integer boxed() { return Limits.BOXED_LIMIT; }
                static int computed() { return Limits.COMPUTED; }
            }
            """;
    private static final String NESTED = """
            public class Outer {
                private int secret = 42;

                public class Inner {
                    int read() {
                        return secret;
                    }
                }
            }
            """;

    @Test
    @DisplayName("M08 §4 · HotSpot resolves lazily: a missing class fails only the method that uses it")
    void missingClass_failsOnlyTheMethodThatUsesIt() throws Exception {
        var compiled = InMemoryCompiler.compile(Map.of("Report", REPORT));
        assertThat(compiled.success()).as("%s", compiled.diagnostics()).isTrue();
        var withoutChart = new InMemoryCompiler.Result(
                true, List.of(), Map.of("Report", compiled.classes().get("Report")));

        Class<?> report =
                Class.forName("Report", true, withoutChart.load("Report").getClassLoader());

        assertThat(report.getMethod("header").invoke(null)).isEqualTo("header");
        assertThatThrownBy(() -> report.getMethod("withChart").invoke(null))
                .cause()
                .isInstanceOf(NoClassDefFoundError.class)
                .hasMessage("Chart");
    }

    @Test
    @DisplayName("M08 §4 · bad bytecode loads, and fails verification with VerifyError when the class is linked")
    void badBytecode_loadsAndFailsVerificationAtLinkTime() throws Exception {
        byte[] bytes = ClassFile.of(ClassFile.StackMapsOption.DROP_STACK_MAPS)
                .build(
                        ClassDesc.of("Broken"),
                        type -> type.withFlags(ClassFile.ACC_PUBLIC)
                                .withMethodBody(
                                        "answer",
                                        MethodTypeDesc.of(ConstantDescs.CD_String),
                                        ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                                        code -> code.iconst_1()
                                                .areturn())); // returns an int where a String is declared
        var broken = new InMemoryCompiler.Result(true, List.of(), Map.of("Broken", bytes));

        Class<?> loaded = broken.load("Broken");

        assertThat(loaded.getName()).isEqualTo("Broken");
        assertThatThrownBy(() -> Class.forName("Broken", true, loaded.getClassLoader()))
                .isInstanceOf(VerifyError.class)
                .hasMessageContaining("Bad type on operand stack");
    }

    @Test
    @DisplayName("M08 §4 · a constant variable carries a ConstantValue attribute and its readers contain the value,"
            + " not a field read")
    void constantVariable_isCopiedIntoItsReaders() {
        var compiled = InMemoryCompiler.compile(Map.of("Limits", CONSTANTS));
        assertThat(compiled.success()).as("%s", compiled.diagnostics()).isTrue();
        ClassFileView limits = ClassFileView.of(compiled.classes().get("Limits"));
        ClassFileView reader = ClassFileView.of(compiled.classes().get("Reader"));

        assertThat(field(limits, "MAX_ITEMS").findAttribute(Attributes.constantValue()))
                .isPresent();
        assertThat(field(limits, "BOXED_LIMIT").findAttribute(Attributes.constantValue()))
                .isEmpty();
        assertThat(fieldReads(reader, "max")).isEmpty();
        assertThat(constants(reader, "max")).containsExactly(50);
        assertThat(fieldReads(reader, "boxed")).containsExactly("Limits.BOXED_LIMIT");
        assertThat(field(limits, "COMPUTED").findAttribute(Attributes.constantValue()))
                .isEmpty();
        assertThat(fieldReads(reader, "computed")).containsExactly("Limits.COMPUTED");
    }

    @Test
    @DisplayName("M08 §4 · since Java 11 a nested class reads a private field directly as a nestmate; for Java 8"
            + " javac adds an access$ bridge")
    void nestmates_replaceAccessBridges() {
        var modern = InMemoryCompiler.compile(Map.of("Outer", NESTED));
        var legacy = InMemoryCompiler.compile(Map.of("Outer", NESTED), "--release", "8", "-Xlint:-options");
        assertThat(modern.success()).as("%s", modern.diagnostics()).isTrue();
        assertThat(legacy.success()).as("%s", legacy.diagnostics()).isTrue();

        ClassFileView modernOuter = ClassFileView.of(modern.classes().get("Outer"));
        ClassFileView modernInner = ClassFileView.of(modern.classes().get("Outer$Inner"));
        ClassFileView legacyOuter = ClassFileView.of(legacy.classes().get("Outer"));

        assertThat(modernOuter.model().findAttribute(Attributes.nestMembers())).isPresent();
        assertThat(modernInner.model().findAttribute(Attributes.nestHost())).isPresent();
        assertThat(modernOuter.methodNames()).noneMatch(name -> name.startsWith("access$"));
        assertThat(fieldReads(modernInner, "read")).contains("Outer.secret");

        assertThat(legacyOuter.model().findAttribute(Attributes.nestMembers())).isEmpty();
        assertThat(legacyOuter.methodNames()).anyMatch(name -> name.startsWith("access$"));
    }

    private static FieldModel field(ClassFileView view, String name) {
        return view.model().fields().stream()
                .filter(f -> f.fieldName().equalsString(name))
                .findFirst()
                .orElseThrow();
    }

    private static MethodModel method(ClassFileView view, String name) {
        return view.model().methods().stream()
                .filter(m -> m.methodName().equalsString(name))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> fieldReads(ClassFileView view, String methodName) {
        return method(view, methodName)
                .code()
                .orElseThrow()
                .elementStream()
                .filter(FieldInstruction.class::isInstance)
                .map(FieldInstruction.class::cast)
                .map(f -> f.owner().asInternalName() + "." + f.name().stringValue())
                .toList();
    }

    private static List<Object> constants(ClassFileView view, String methodName) {
        return method(view, methodName)
                .code()
                .orElseThrow()
                .elementStream()
                .filter(ConstantInstruction.class::isInstance)
                .map(ConstantInstruction.class::cast)
                .map(c -> (Object) c.constantValue())
                .toList();
    }
}
