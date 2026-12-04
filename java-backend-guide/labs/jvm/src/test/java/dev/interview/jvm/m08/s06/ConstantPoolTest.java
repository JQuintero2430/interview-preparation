package dev.interview.jvm.m08.s06;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.InterfaceMethodRefEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// JVMS §4.4 and §4.3: a call site refers to its target only by class name, method name and descriptor, held in
// the constant pool; nothing in the caller points at the target's code.
class ConstantPoolTest {

    private final ClassModel callSites = Bytecode.of(CallSites.class);

    @Test
    @DisplayName("M08 §6 · the constant pool names each target by class, name and descriptor")
    void constantPool_holdsSymbolicReferences() {
        assertThat(refs(MethodRefEntry.class))
                .contains("java/util/ArrayList.size:()I", "java/lang/String.valueOf:(I)Ljava/lang/String;");
        assertThat(refs(InterfaceMethodRefEntry.class)).contains("java/util/List.size:()I");
    }

    @Test
    @DisplayName("M08 §6 · descriptors encode parameter and return types: (II)I, (JI)J, (Ljava/util/List;)I")
    void descriptors_encodeTypes() {
        ClassModel stackMachine = Bytecode.of(StackMachine.class);

        assertThat(descriptor(stackMachine, "perimeter")).isEqualTo("(II)I");
        assertThat(descriptor(stackMachine, "scaled")).isEqualTo("(JI)J");
        assertThat(descriptor(callSites, "interfaceCall")).isEqualTo("(Ljava/util/List;)I");
        assertThat(descriptor(callSites, "create")).isEqualTo("()Ldev/interview/jvm/m08/s06/CallSites;");
    }

    private List<String> refs(Class<? extends MemberRefEntry> kind) {
        return StreamSupport.stream(callSites.constantPool().spliterator(), false)
                .filter(kind::isInstance)
                .map(MemberRefEntry.class::cast)
                .map(ref -> ref.owner().asInternalName() + "." + ref.name().stringValue() + ":"
                        + ref.type().stringValue())
                .toList();
    }

    private static String descriptor(ClassModel model, String method) {
        return Bytecode.method(model, method).methodType().stringValue();
    }
}
