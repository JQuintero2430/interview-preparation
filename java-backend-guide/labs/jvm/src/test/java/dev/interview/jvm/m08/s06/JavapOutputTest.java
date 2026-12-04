package dev.interview.jvm.m08.s06;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.spi.ToolProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Runs the JDK's javap through java.util.spi.ToolProvider, the way §6 shows it from the command line.
class JavapOutputTest {

    @Test
    @DisplayName("M08 §6 · javap -c -v -p prints the constant pool, the descriptor, stack and locals, and the code")
    void javap_printsTheDisassembly() throws Exception {
        String output = javap("-c", "-v", "-p", "-cp", classesDirectory(), StackMachine.class.getName());

        assertThat(output)
                .contains("Constant pool:")
                .contains("public static int perimeter(int, int);")
                .contains("descriptor: (II)I")
                .contains("stack=2, locals=3, args_size=2")
                .contains("0: iload_0", "1: iload_1", "2: iadd", "3: istore_2", "4: iload_2", "5: iconst_2")
                .contains("6: imul", "7: ireturn")
                .contains("descriptor: (JI)J")
                .contains("stack=4, locals=5, args_size=2");
    }

    @Test
    @DisplayName("M08 §6 · javap shows each call's constant-pool index, its symbolic target and the bootstrap methods")
    void javap_showsSymbolicTargets() throws Exception {
        String output = javap("-c", "-v", "-p", "-cp", classesDirectory(), CallSites.class.getName());

        assertThat(output)
                .containsPattern("invokeinterface #\\d+,\\s+1\\s+// InterfaceMethod java/util/List.size:\\(\\)I")
                .containsPattern("invokevirtual #\\d+\\s+// Method java/util/ArrayList.size:\\(\\)I")
                .containsPattern(
                        "invokedynamic #\\d+,\\s+0\\s+// InvokeDynamic #\\d+:makeConcatWithConstants:\\(Ljava/lang/String;I\\)Ljava/lang/String;")
                .contains("BootstrapMethods:")
                .contains("REF_invokeStatic java/lang/invoke/LambdaMetafactory.metafactory:")
                .contains(
                        "REF_invokeStatic dev/interview/jvm/m08/s06/CallSites.lambda$parser$0:(Ljava/lang/String;)Ljava/lang/Integer;")
                .contains("REF_invokeStatic java/lang/invoke/StringConcatFactory.makeConcatWithConstants:")
                .contains("REF_invokeStatic java/lang/runtime/SwitchBootstraps.typeSwitch:");
    }

    private static String javap(String... args) {
        ToolProvider javap = ToolProvider.findFirst("javap").orElseThrow();
        StringWriter out = new StringWriter();
        int exit = javap.run(new PrintWriter(out), new PrintWriter(out), args);
        assertThat(exit).as(out.toString()).isZero();
        return out.toString();
    }

    private static String classesDirectory() throws Exception {
        return Path.of(StackMachine.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();
    }
}
