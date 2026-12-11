package dev.interview.jvm.m10.s01;

import static java.lang.constant.ConstantDescs.CD_int;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.util.ArrayList;
import java.util.List;

// Child-JVM main for §1: generates classes, each with one arithmetic method, and keeps every method hot,
// so the JIT compiles them and code-cache cleaning finds nothing cold to throw away. Run it with a tiny
// -XX:ReservedCodeCacheSize; it stops once the code cache is mostly used and has not grown for several classes in a
// row (the compiler has stopped), or after the given number of classes.
public final class CodeCacheFiller {

    private static final int CALLS_TO_GET_HOT = 20_000;
    private static final int CALLS_TO_STAY_HOT = 50;
    private static final int ARITHMETIC_STEPS = 400;
    private static final int CLASSES_WITHOUT_GROWTH = 10;
    private static final double MOSTLY_USED = 0.8;
    private static final MethodType INT_TO_INT = MethodType.methodType(int.class, int.class);

    private static long sink;

    private CodeCacheFiller() {}

    public static void main(String[] args) throws Throwable {
        int maxClasses = Integer.parseInt(args[0]);
        List<MethodHandle> methods = new ArrayList<>();
        long largestUse = 0;
        int classesWithoutGrowth = 0;
        while (methods.size() < maxClasses && classesWithoutGrowth < CLASSES_WITHOUT_GROWTH) {
            MethodHandle method = defineClass(methods.size());
            methods.add(method);
            callAll(List.of(method), CALLS_TO_GET_HOT);
            callAll(methods, CALLS_TO_STAY_HOT);
            MemoryUsage usage = codeCacheUsage();
            boolean grew = usage.getUsed() > largestUse || usage.getUsed() < usage.getMax() * MOSTLY_USED;
            classesWithoutGrowth = grew ? 0 : classesWithoutGrowth + 1;
            largestUse = Math.max(largestUse, usage.getUsed());
        }
        System.out.println("classes " + methods.size());
    }

    private static MethodHandle defineClass(int index) throws ReflectiveOperationException {
        byte[] bytes = ClassFile.of()
                .build(
                        ClassDesc.of(CodeCacheFiller.class.getPackageName() + ".Generated" + index),
                        clazz -> clazz.withMethodBody(
                                "apply",
                                MethodTypeDesc.of(CD_int, CD_int),
                                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                                CodeCacheFiller::arithmetic));
        MethodHandles.Lookup lookup = MethodHandles.lookup().defineHiddenClass(bytes, true);
        return lookup.findStatic(lookup.lookupClass(), "apply", INT_TO_INT);
    }

    // x = ((x ^ (x * k)) << 3) repeated: enough bytecode for a large compiled method, nothing the JIT can fold.
    private static void arithmetic(CodeBuilder code) {
        code.iload(0);
        for (int step = 0; step < ARITHMETIC_STEPS; step++) {
            code.iload(0).ldc(step * 31 + 7).imul().ixor().iconst_3().ishl();
        }
        code.ireturn();
    }

    private static void callAll(List<MethodHandle> methods, int calls) throws Throwable {
        for (MethodHandle method : methods) {
            for (int i = 0; i < calls; i++) {
                sink += (int) method.invokeExact(i);
            }
        }
    }

    // With a code cache under 240 MiB the cache is not segmented and has one pool named "CodeCache".
    private static MemoryUsage codeCacheUsage() {
        return ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> pool.getName().equals("CodeCache"))
                .map(MemoryPoolMXBean::getUsage)
                .findFirst()
                .orElseThrow();
    }
}
