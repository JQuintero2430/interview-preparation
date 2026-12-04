package dev.interview.jvm.m08.s07;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.AccessFlag;

// Defines a hidden class at run time, the way LambdaMetafactory and proxy generators do: bytes written with the
// Class-File API, then Lookup.defineHiddenClass. The generated class has one method, static String greeting().
public final class HiddenClassFactory {

    public static final String NAME = "dev.interview.jvm.m08.s07.Generated";

    private static final MethodTypeDesc RETURNS_STRING = MethodTypeDesc.of(ConstantDescs.CD_String);

    private HiddenClassFactory() {}

    public static MethodHandles.Lookup define(String greeting) throws IllegalAccessException {
        int flags = AccessFlag.PUBLIC.mask() | AccessFlag.STATIC.mask();
        byte[] bytes = ClassFile.of()
                .build(
                        ClassDesc.of(NAME),
                        clazz -> clazz.withMethodBody(
                                "greeting",
                                RETURNS_STRING,
                                flags,
                                code -> code.ldc(greeting).areturn()));
        return MethodHandles.lookup().defineHiddenClass(bytes, true);
    }
}
