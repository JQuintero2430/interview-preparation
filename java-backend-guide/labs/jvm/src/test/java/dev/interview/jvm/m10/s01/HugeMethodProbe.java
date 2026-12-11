package dev.interview.jvm.m10.s01;

import static java.lang.constant.ConstantDescs.CD_int;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// Child-JVM main for §1: generates the class <package>.Generated with one static method "apply" of the given number
// of arithmetic steps (about 7 bytecode bytes each), prints the method's bytecode size and calls it often enough to
// make it hot. Generated code (parsers, mappers, big switch tables) is how real methods grow past 8,000 bytes.
public final class HugeMethodProbe {

    static final String CLASS_NAME = HugeMethodProbe.class.getPackageName() + ".Generated";
    private static final int CALLS = 200_000;

    private HugeMethodProbe() {}

    public static void main(String[] args) throws Throwable {
        int steps = Integer.parseInt(args[0]);
        byte[] bytes = ClassFile.of()
                .build(
                        ClassDesc.of(CLASS_NAME),
                        clazz -> clazz.withMethodBody(
                                "apply",
                                MethodTypeDesc.of(CD_int, CD_int),
                                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                                code -> arithmetic(code, steps)));
        System.out.println("bytecode bytes " + codeLength(bytes));
        Class<?> generated = MethodHandles.lookup().defineClass(bytes);
        MethodHandle apply =
                MethodHandles.lookup().findStatic(generated, "apply", MethodType.methodType(int.class, int.class));
        long sum = 0;
        for (int i = 0; i < CALLS; i++) {
            sum += (int) apply.invokeExact(i);
        }
        System.out.println("result " + sum);
    }

    private static void arithmetic(CodeBuilder code, int steps) {
        code.iload(0);
        for (int step = 0; step < steps; step++) {
            code.iload(0).ldc(step * 31 + 7).imul().ixor().iconst_3().ishl();
        }
        code.ireturn();
    }

    private static int codeLength(byte[] classBytes) {
        ClassModel model = ClassFile.of().parse(classBytes);
        return model.methods()
                .getFirst()
                .findAttribute(Attributes.code())
                .orElseThrow()
                .codeLength();
    }
}
