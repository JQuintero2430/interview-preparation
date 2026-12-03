package dev.interview.jvm.m08.s05;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.ref.WeakReference;
import java.util.Map;

// Child-JVM main for ClassLoadingLogTest: run with -Xlog:class+load and -Xlog:class+unload, it loads one class
// in a throwaway loader, drops every reference, and asks for a full GC so the class can be unloaded.
public final class ClassLoadingLogProbe {

    private ClassLoadingLogProbe() {}

    public static void main(String[] args) throws Exception {
        WeakReference<ClassLoader> loader = loadAndDrop();
        for (int attempt = 0; attempt < 10 && !loader.refersTo(null); attempt++) {
            System.gc();
        }
        System.out.println("loader collected: " + loader.refersTo(null));
    }

    private static WeakReference<ClassLoader> loadAndDrop() throws ClassNotFoundException {
        byte[] widget = ClassFile.of().build(ClassDesc.of("Widget"), builder -> {});
        ClassLoader loader =
                new InMemoryClassLoader("plugin", Map.of("Widget", widget), ClassLoader.getSystemClassLoader());
        System.out.println("loaded " + loader.loadClass("Widget").getName());
        return new WeakReference<>(loader);
    }
}
