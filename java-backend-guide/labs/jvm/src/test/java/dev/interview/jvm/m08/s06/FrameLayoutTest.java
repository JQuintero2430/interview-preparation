package dev.interview.jvm.m08.s06;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassModel;
import java.lang.classfile.attribute.CodeAttribute;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// JVMS §2.6: a frame holds a local variable array and an operand stack, whose sizes javac computes and writes in
// the Code attribute as max_locals and max_stack (JVMS §4.7.3).
class FrameLayoutTest {

    private final ClassModel stackMachine = Bytecode.of(StackMachine.class);

    @Test
    @DisplayName("M08 §6 · perimeter runs on the operand stack: load, load, add, store, load, push 2, multiply, return")
    void perimeter_isAStackMachineProgram() {
        assertThat(Bytecode.opcodes(stackMachine, "perimeter"))
                .containsExactly("iload_0", "iload_1", "iadd", "istore_2", "iload_2", "iconst_2", "imul", "ireturn");
        assertThat(sizes(stackMachine, "perimeter")).isEqualTo(new Sizes(2, 3));
    }

    @Test
    @DisplayName("M08 §6 · a long local takes two slots")
    void longLocal_takesTwoSlots() {
        // value: slots 0-1, factor: slot 2, result: slots 3-4
        assertThat(Bytecode.opcodes(stackMachine, "scaled"))
                .containsExactly("lload_0", "iload_2", "i2l", "lmul", "lstore_3", "lload_3", "lreturn");
        assertThat(sizes(stackMachine, "scaled")).isEqualTo(new Sizes(4, 5));
    }

    @Test
    @DisplayName("M08 §6 · in an instance method slot 0 holds this")
    void instanceMethod_slotZeroIsThis() {
        ClassModel callSites = Bytecode.of(CallSites.class);

        assertThat(Bytecode.opcodes(callSites, "privateCall")).containsExactly("aload_0", "invokevirtual", "ireturn");
        assertThat(sizes(callSites, "privateCall")).isEqualTo(new Sizes(1, 1));
    }

    private static Sizes sizes(ClassModel model, String method) {
        CodeAttribute attribute =
                Bytecode.method(model, method).findAttribute(Attributes.code()).orElseThrow();
        return new Sizes(attribute.maxStack(), attribute.maxLocals());
    }

    private record Sizes(int maxStack, int maxLocals) {}
}
