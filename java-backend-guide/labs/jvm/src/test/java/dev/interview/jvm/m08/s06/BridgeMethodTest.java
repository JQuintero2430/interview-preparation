package dev.interview.jvm.m08.s06;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.reflect.AccessFlag;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// A method the source never declared: the bridge javac adds because erasure turns Comparable<Version>.compareTo
// into compareTo(Object) (module 03 owns erasure).
class BridgeMethodTest {

    @Test
    @DisplayName(
            "M08 §6 · Comparable<Version> gets a synthetic bridge compareTo(Object) that casts and calls compareTo(Version)")
    void genericInterface_getsABridge() {
        ClassModel version = Bytecode.of(Version.class);
        List<MethodModel> compareTo = Bytecode.methods(version, "compareTo").toList();

        MethodModel bridge = compareTo.stream()
                .filter(m -> m.methodType().equalsString("(Ljava/lang/Object;)I"))
                .findFirst()
                .orElseThrow();

        assertThat(compareTo).hasSize(2);
        assertThat(bridge.flags().flags()).contains(AccessFlag.BRIDGE, AccessFlag.SYNTHETIC);
        assertThat(Bytecode.opcodes(bridge))
                .containsExactly("aload_0", "aload_1", "checkcast", "invokevirtual", "ireturn");
    }
}
