package dev.interview.jvm.m08.outputs;

import dev.interview.jvm.m08.s05.Greeter;
import java.util.List;
import java.util.ServiceLoader;
import java.util.function.Supplier;

// Q08.19 (Bug hunt): a provider lookup that works on the request thread and finds nothing on a pool thread.
public final class Q08_19 {

    private Q08_19() {}

    // The bug: ServiceLoader.load(Class) searches the current thread's context class loader, whatever it is.
    public static List<String> greetAll(String name) {
        return greet(ServiceLoader.load(Greeter.class), name);
    }

    // Fix 1: name the loader that holds the providers.
    public static List<String> greetAll(String name, ClassLoader providers) {
        return greet(ServiceLoader.load(Greeter.class, providers), name);
    }

    // Fix 2, for code you cannot change: run the task with the right context loader, and always restore it.
    public static <T> Supplier<T> withContextLoader(ClassLoader loader, Supplier<T> task) {
        return () -> {
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(loader);
            try {
                return task.get();
            } finally {
                thread.setContextClassLoader(previous);
            }
        };
    }

    private static List<String> greet(ServiceLoader<Greeter> greeters, String name) {
        return greeters.stream().map(provider -> provider.get().greet(name)).toList();
    }
}
