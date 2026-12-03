package dev.interview.jvm.m08.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.InMemoryCompiler;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// ServiceLoader.load(Class) searches the calling thread's context class loader, not the caller's loader.
class ContextClassLoaderTest {

    private static final String IMPLEMENTATION = """
            package com.acme.plugin;

            import dev.interview.jvm.m08.s05.Greeter;

            public class HelloGreeter implements Greeter {
                @Override
                public String greet(String name) {
                    return "hello " + name;
                }
            }
            """;

    @TempDir
    Path dir;

    @Test
    @DisplayName("M08 §5 · ServiceLoader.load(Class) looks in the thread context loader")
    void serviceLoader_usesTheContextLoader() throws Exception {
        try (URLClassLoader plugin = new URLClassLoader(new URL[] {pluginJar()}, appLoader())) {
            assertThat(greetersVisibleWithContextLoader(appLoader())).isEmpty();
            assertThat(greetersVisibleWithContextLoader(plugin)).containsExactly("hello Ana");
        }
    }

    @Test
    @DisplayName("M08 §5 · ServiceLoader.load(Class, loader) ignores the thread context loader")
    void serviceLoader_withExplicitLoader() throws Exception {
        try (URLClassLoader plugin = new URLClassLoader(new URL[] {pluginJar()}, appLoader())) {
            List<String> greetings = ServiceLoader.load(Greeter.class, plugin).stream()
                    .map(provider -> provider.get().greet("Ana"))
                    .toList();

            assertThat(Thread.currentThread().getContextClassLoader()).isNotSameAs(plugin);
            assertThat(greetings).containsExactly("hello Ana");
        }
    }

    // Sets the context loader only for the lookup and always restores it (lab rule: no leaked global state).
    private static List<String> greetersVisibleWithContextLoader(ClassLoader contextLoader) {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(contextLoader);
        try {
            return ServiceLoader.load(Greeter.class).stream()
                    .map(provider -> provider.get().greet("Ana"))
                    .toList();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    private URL pluginJar() throws Exception {
        Map<String, byte[]> classFiles = InMemoryCompiler.compile(
                        Map.of(Formatters.sourcePath("com.acme.plugin.HelloGreeter"), IMPLEMENTATION))
                .classes();
        Map<String, String> services =
                Map.of("META-INF/services/" + Greeter.class.getName(), "com.acme.plugin.HelloGreeter\n");
        return Jars.write(dir.resolve("plugin.jar"), classFiles, services)
                .toUri()
                .toURL();
    }

    private static ClassLoader appLoader() {
        return ContextClassLoaderTest.class.getClassLoader();
    }
}
