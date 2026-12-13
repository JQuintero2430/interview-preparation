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
import java.util.ArrayList;
import java.util.List;
import javax.management.ObjectName;

// Child-JVM main for §1: generates classes, each with one arithmetic method, and keeps every method hot,
// so the JIT compiles them and code-cache cleaning finds nothing cold to throw away. Run it with a tiny
// -XX:ReservedCodeCacheSize; it stops once the JVM reports that compilation is disabled (asked through the
// Compiler.codecache diagnostic command, the in-process twin of `jcmd <pid> Compiler.codecache`), or after the given
// number of classes. Asking the JVM, rather than guessing from the pool's usage, keeps the result independent of how
// fast the background compiler threads run when other JVMs load the machine (HOUSE-20).
public final class CodeCacheFiller {

    private static final int CALLS_TO_GET_HOT = 20_000;
    private static final int CALLS_TO_STAY_HOT = 50;
    private static final int ARITHMETIC_STEPS = 400;
    private static final MethodType INT_TO_INT = MethodType.methodType(int.class, int.class);

    private static long sink;

    private CodeCacheFiller() {}

    public static void main(String[] args) throws Throwable {
        int maxClasses = Integer.parseInt(args[0]);
        List<MethodHandle> methods = new ArrayList<>();
        while (methods.size() < maxClasses && !compilationDisabled()) {
            MethodHandle method = defineClass(methods.size());
            methods.add(method);
            callAll(List.of(method), CALLS_TO_GET_HOT);
            callAll(methods, CALLS_TO_STAY_HOT);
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

    // The last line of Compiler.codecache reads "Compilation: enabled, ..." or "Compilation: disabled (...), ...".
    private static boolean compilationDisabled() throws Exception {
        Object report = ManagementFactory.getPlatformMBeanServer()
                .invoke(
                        new ObjectName("com.sun.management:type=DiagnosticCommand"),
                        "compilerCodecache",
                        new Object[] {null},
                        new String[] {String[].class.getName()});
        return report.toString().contains("Compilation: disabled");
    }
}
