package dev.interview.jvm.m08.s05;

import java.util.Map;

// A parent-first class loader for class files held in memory. It overrides only findClass, so the inherited
// loadClass keeps the cache lookup, the delegation to the parent and the per-class-name locking.
public class InMemoryClassLoader extends ClassLoader {

    static {
        registerAsParallelCapable(); // each subclass must register itself as well
    }

    private final Map<String, byte[]> classFiles;

    public InMemoryClassLoader(String name, Map<String, byte[]> classFiles, ClassLoader parent) {
        super(name, parent);
        this.classFiles = Map.copyOf(classFiles);
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        byte[] bytes = classFiles.get(name);
        if (bytes == null) {
            throw new ClassNotFoundException(name);
        }
        return defineClass(name, bytes, 0, bytes.length);
    }

    protected final boolean hasClassFile(String name) {
        return classFiles.containsKey(name);
    }
}
