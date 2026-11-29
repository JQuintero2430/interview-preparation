package dev.interview.javalanguage.m07.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import dev.interview.javalanguage.m05.support.ClassFileView;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.constant.ClassDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.runtime.SwitchBootstraps;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// How javac 25 compiles a pattern switch, read with the Class-File API, and what the bootstrap's call site returns.
class PatternSwitchCompiledFormTest {

    private static final String SOURCE = """
            class Use {
                enum Coin { HEADS, TAILS }

                static String guarded(Object o) {
                    return switch (o) {
                        case String s when s.length() > 3 -> "long text";
                        case String s -> "short text";
                        case Integer i when i > 0 -> "positive";
                        case Integer i -> "other integer";
                        default -> "other";
                    };
                }

                static String nullable(Object o) {
                    return switch (o) {
                        case null -> "null";
                        case String s -> "text";
                        default -> "other";
                    };
                }

                static int coin(Coin c) {
                    return switch (c) {
                        case HEADS -> 0;
                        case Coin x when x.ordinal() > 0 -> 1;
                        case Coin x -> 2;
                    };
                }

                static int classic(String s) {
                    return switch (s) {
                        case "a" -> 1;
                        case "b" -> 2;
                        default -> 0;
                    };
                }
            }
            """;

    private static ClassFileView view() {
        var result = InMemoryCompiler.compile(Map.of("Use", SOURCE), "--release", "25");
        assertThat(result.success()).isTrue();
        return ClassFileView.of(result.classes().get("Use"));
    }

    private static List<CodeElement> code(ClassFileView view, String method) {
        return view.model().methods().stream()
                .filter(m -> m.methodName().equalsString(method))
                .findFirst()
                .orElseThrow()
                .code()
                .orElseThrow()
                .elementList();
    }

    private static List<String> invokedMethods(ClassFileView view, String method) {
        return code(view, method).stream()
                .filter(InvokeInstruction.class::isInstance)
                .map(e -> ((InvokeInstruction) e).owner().asInternalName() + "." + ((InvokeInstruction) e).name())
                .toList();
    }

    private static List<String> labelsOf(ClassFileView view, String method) {
        return code(view, method).stream()
                .filter(InvokeDynamicInstruction.class::isInstance)
                .map(InvokeDynamicInstruction.class::cast)
                .flatMap(indy -> indy.bootstrapArgs().stream())
                .map(arg -> arg instanceof ClassDesc desc ? desc.displayName() : String.valueOf(arg))
                .toList();
    }

    @Test
    @DisplayName("M07 §5 · a pattern switch compiles to SwitchBootstraps.typeSwitch")
    void patternSwitch_usesTypeSwitch() {
        var view = view();

        assertThat(view.bootstrapMethodsIn("guarded"))
                .as("one call site, even with two guards")
                .containsExactly("java.lang.runtime.SwitchBootstraps.typeSwitch");
        assertThat(labelsOf(view, "guarded"))
                .as("one static argument per case label, in source order; default has none")
                .containsExactly("String", "String", "Integer", "Integer");
        assertThat(view.bootstrapMethodsIn("coin")).containsExactly("java.lang.runtime.SwitchBootstraps.enumSwitch");
        assertThat(view.bootstrapMethodsIn("classic"))
                .as("a classic String switch")
                .isEmpty();
    }

    @Test
    @DisplayName("M07 §5 · a failed guard jumps back to the same call site with a later restart index")
    void failedGuard_jumpsBackToTheCallSite() {
        List<CodeElement> elements = code(view(), "guarded");
        Map<Label, Integer> positions = new HashMap<>();
        for (int i = 0; i < elements.size(); i++) {
            if (elements.get(i) instanceof LabelTarget target) {
                positions.put(target.label(), i);
            }
        }
        int site = elements.indexOf(elements.stream()
                .filter(InvokeDynamicInstruction.class::isInstance)
                .findFirst()
                .orElseThrow());

        long backwardJumps = elements.stream()
                .filter(BranchInstruction.class::isInstance)
                .map(BranchInstruction.class::cast)
                .filter(branch -> branch.opcode() == Opcode.GOTO && positions.get(branch.target()) < site)
                .count();

        assertThat(backwardJumps).as("one per guard").isEqualTo(2);
    }

    @Test
    @DisplayName("M07 §5 · without case null, javac calls Objects.requireNonNull before the call site")
    void nullCheck_isEmittedOnlyWithoutCaseNull() {
        var view = view();

        assertThat(invokedMethods(view, "guarded")).startsWith("java/util/Objects.requireNonNull");
        assertThat(invokedMethods(view, "nullable")).doesNotContain("java/util/Objects.requireNonNull");
    }

    @Test
    @DisplayName("M07 §5 · typeSwitch returns the first matching label from the restart index, -1 for null")
    void typeSwitch_callSiteContract() throws Throwable {
        MethodHandle site = SwitchBootstraps.typeSwitch(
                        MethodHandles.lookup(),
                        "typeSwitch",
                        MethodType.methodType(int.class, Object.class, int.class),
                        String.class,
                        CharSequence.class,
                        Integer.class)
                .dynamicInvoker();

        assertThat((int) site.invokeExact((Object) "s", 0)).isEqualTo(0);
        assertThat((int) site.invokeExact((Object) "s", 1))
                .as("restart after a failed guard")
                .isEqualTo(1);
        assertThat((int) site.invokeExact((Object) "s", 2))
                .as("no label left: the label count")
                .isEqualTo(3);
        assertThat((int) site.invokeExact((Object) new StringBuilder(), 0)).isEqualTo(1);
        assertThat((int) site.invokeExact((Object) 2.5, 0)).isEqualTo(3);
        assertThat((int) site.invokeExact((Object) null, 0)).isEqualTo(-1);
    }
}
