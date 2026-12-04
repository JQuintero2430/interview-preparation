package dev.interview.jvm.m08.s06;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

// Reads compiled class files with the Class-File API and renders invoke instructions as short strings
// ("invokevirtual java/util/ArrayList.size()I"), so tests read like javap output.
final class Bytecode {

    private Bytecode() {}

    static ClassModel of(Class<?> type) {
        String resource = type.getSimpleName() + ".class";
        try (InputStream in = Objects.requireNonNull(type.getResourceAsStream(resource), resource)) {
            return ClassFile.of().parse(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static ClassModel of(byte[] bytes) {
        return ClassFile.of().parse(bytes);
    }

    static MethodModel method(ClassModel model, String name) {
        return methods(model, name).findFirst().orElseThrow(() -> new AssertionError("no method " + name));
    }

    static Stream<MethodModel> methods(ClassModel model, String name) {
        return model.methods().stream().filter(method -> method.methodName().equalsString(name));
    }

    static List<String> invokes(ClassModel model, String methodName) {
        return instructions(model, methodName).stream()
                .flatMap(Bytecode::describeInvoke)
                .toList();
    }

    static List<String> opcodes(ClassModel model, String methodName) {
        return opcodes(method(model, methodName));
    }

    static List<String> opcodes(MethodModel method) {
        return instructions(method).stream()
                .map(instruction -> instruction.opcode().name().toLowerCase())
                .toList();
    }

    private static List<Instruction> instructions(ClassModel model, String methodName) {
        return instructions(method(model, methodName));
    }

    private static List<Instruction> instructions(MethodModel method) {
        return method.code()
                .orElseThrow()
                .elementStream()
                .filter(Instruction.class::isInstance)
                .map(Instruction.class::cast)
                .toList();
    }

    private static Stream<String> describeInvoke(CodeElement element) {
        return switch (element) {
            case InvokeInstruction invoke ->
                Stream.of("%s %s.%s%s"
                        .formatted(
                                invoke.opcode().name().toLowerCase(),
                                invoke.owner().asInternalName(),
                                invoke.name().stringValue(),
                                invoke.type().stringValue()));
            case InvokeDynamicInstruction indy ->
                Stream.of("invokedynamic %s via %s.%s"
                        .formatted(
                                indy.name().stringValue(),
                                indy.bootstrapMethod().owner().displayName(),
                                indy.bootstrapMethod().methodName()));
            default -> Stream.empty();
        };
    }
}
