package dev.interview.jvm.m08.s06;

import static java.lang.constant.ConstantDescs.CD_String;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;

// Writes, with the Class-File API (java.lang.classfile), a class whose methods first() and second() each hold one
// invokedynamic call site bootstrapped by a CountingBootstrap method. The Java language has no syntax for an
// arbitrary invokedynamic, so the class is generated directly.
public final class IndyClassWriter {

    private static final ClassDesc BOOTSTRAP_OWNER = ClassDesc.of(CountingBootstrap.class.getName());
    private static final MethodTypeDesc BOOTSTRAP_TYPE = MethodTypeDesc.of(
            ConstantDescs.CD_CallSite, ConstantDescs.CD_MethodHandles_Lookup, CD_String, ConstantDescs.CD_MethodType);
    private static final MethodTypeDesc RETURNS_STRING = MethodTypeDesc.of(CD_String);

    private IndyClassWriter() {}

    public static byte[] write(String className, String bootstrapName) {
        DirectMethodHandleDesc bootstrap = MethodHandleDesc.ofMethod(
                DirectMethodHandleDesc.Kind.STATIC, BOOTSTRAP_OWNER, bootstrapName, BOOTSTRAP_TYPE);
        return ClassFile.of().build(ClassDesc.of(className), clazz -> {
            withCallSite(clazz, "first", bootstrap);
            withCallSite(clazz, "second", bootstrap);
        });
    }

    private static void withCallSite(ClassBuilder clazz, String methodName, DirectMethodHandleDesc bootstrap) {
        int flags = AccessFlag.PUBLIC.mask() | AccessFlag.STATIC.mask();
        clazz.withMethodBody(
                methodName,
                RETURNS_STRING,
                flags,
                code -> code.invokedynamic(DynamicCallSiteDesc.of(bootstrap, "greeting", RETURNS_STRING))
                        .areturn());
    }
}
