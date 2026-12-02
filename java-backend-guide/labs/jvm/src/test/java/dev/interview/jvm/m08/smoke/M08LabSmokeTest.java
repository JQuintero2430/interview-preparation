package dev.interview.jvm.m08.smoke;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.InMemoryCompiler;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class M08LabSmokeTest {

    private static final String CALLS = """
            import java.util.ArrayList;
            import java.util.List;

            class Calls {
                static int sizes(ArrayList<String> array, List<String> list) {
                    return array.size() + list.size();
                }
            }
            """;

    @Test
    @DisplayName(
            "M08 smoke · the application loader's parent is the platform loader, whose parent is the bootstrap (null)")
    void loaderChain_endsAtBootstrap() {
        ClassLoader application = M08LabSmokeTest.class.getClassLoader();

        assertThat(application).isSameAs(ClassLoader.getSystemClassLoader());
        assertThat(application.getParent()).isSameAs(ClassLoader.getPlatformClassLoader());
        assertThat(application.getParent().getParent()).isNull();
        assertThat(String.class.getClassLoader()).isNull();
    }

    @Test
    @DisplayName(
            "M08 smoke · a call through a class type compiles to invokevirtual, through an interface type to invokeinterface")
    void callSites_compileToTheirInvokeInstructions() {
        var result = InMemoryCompiler.compile(Map.of("Calls", CALLS), "--release", "25");
        assertThat(result.success()).isTrue();

        ClassModel model = ClassFile.of().parse(result.classes().get("Calls"));
        List<Opcode> invokes = model.methods().stream()
                .filter(method -> method.methodName().equalsString("sizes"))
                .flatMap(method -> method.code().stream())
                .flatMap(code -> code.elementStream())
                .filter(InvokeInstruction.class::isInstance)
                .map(element -> ((InvokeInstruction) element).opcode())
                .toList();

        assertThat(invokes).containsExactly(Opcode.INVOKEVIRTUAL, Opcode.INVOKEINTERFACE);
    }

    @Test
    @DisplayName("M08 smoke · a child JVM reports UseCompactObjectHeaders false by default and true when enabled")
    void compactObjectHeaders_areOffByDefault() throws Exception {
        var byDefault = ChildJvm.run(VmOptionProbe.class.getName(), List.of(), List.of("UseCompactObjectHeaders"));
        var enabled = ChildJvm.run(
                VmOptionProbe.class.getName(),
                List.of("-XX:+UseCompactObjectHeaders"),
                List.of("UseCompactObjectHeaders"));

        assertThat(byDefault.exitCode()).isZero();
        assertThat(byDefault.lines()).containsExactly("UseCompactObjectHeaders=false");
        assertThat(enabled.exitCode()).isZero();
        assertThat(enabled.lines()).containsExactly("UseCompactObjectHeaders=true");
    }
}
