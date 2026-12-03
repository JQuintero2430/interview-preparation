package dev.interview.jvm.m08.s05;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

// A child-first loader, as plugin hosts and web containers use: its own classes win over the parent's, except
// for java.* (which only the built-in loaders may define) and the packages shared with the host.
public final class ChildFirstClassLoader extends InMemoryClassLoader {

    static {
        registerAsParallelCapable();
    }

    private final List<String> parentFirstPrefixes;

    public ChildFirstClassLoader(
            String name, Map<String, byte[]> classFiles, ClassLoader parent, List<String> sharedPrefixes) {
        super(name, classFiles, parent);
        this.parentFirstPrefixes =
                Stream.concat(Stream.of("java."), sharedPrefixes.stream()).toList();
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (isParentFirst(name)) {
            return super.loadClass(name, resolve);
        }
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                loaded = hasClassFile(name) ? findClass(name) : Class.forName(name, false, getParent());
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }

    private boolean isParentFirst(String name) {
        return parentFirstPrefixes.stream().anyMatch(name::startsWith);
    }
}
