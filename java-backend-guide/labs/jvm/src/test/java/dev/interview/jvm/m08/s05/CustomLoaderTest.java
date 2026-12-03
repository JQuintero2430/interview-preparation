package dev.interview.jvm.m08.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.support.InMemoryCompiler;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Custom loaders: parent-first (override findClass) versus child-first (override loadClass), and what
// ClassLoader.defineClass refuses whatever the loader's policy.
class CustomLoaderTest {

    private static final String SHARED_API = "dev.interview.jvm.m08.s05.";
    private static final String PLUGIN = """
            package com.acme.plugin;

            import dev.interview.jvm.m08.s05.Greeter;

            public class HelloGreeter implements Greeter {
                @Override
                public String greet(String name) {
                    return "hello " + name + " from " + com.acme.util.Formatter.version();
                }
            }
            """;

    private final ClassLoader host = new InMemoryClassLoader("host", Formatters.version("1.0"), appLoader());

    @Test
    @DisplayName("M08 §5 · a parent-first loader returns the parent's version of a class it also holds")
    void parentFirst_parentWins() throws Exception {
        ClassLoader plugin = new InMemoryClassLoader("plugin", Formatters.version("2.0"), host);

        Class<?> formatter = plugin.loadClass(Formatters.NAME);

        assertThat(Formatters.versionOf(formatter)).isEqualTo("1.0");
        assertThat(formatter.getClassLoader()).isSameAs(host);
    }

    @Test
    @DisplayName("M08 §5 · a child-first loader can load a second version of a class the parent already has")
    void childFirst_loadsItsOwnVersion() throws Exception {
        ClassLoader plugin = new ChildFirstClassLoader("plugin", Formatters.version("2.0"), host, List.of());

        Class<?> pluginFormatter = plugin.loadClass(Formatters.NAME);
        Class<?> hostFormatter = host.loadClass(Formatters.NAME);

        assertThat(Formatters.versionOf(pluginFormatter)).isEqualTo("2.0");
        assertThat(Formatters.versionOf(hostFormatter)).isEqualTo("1.0");
        assertThat(pluginFormatter.getName()).isEqualTo(hostFormatter.getName());
        assertThat(pluginFormatter).isNotSameAs(hostFormatter);
    }

    @Test
    @DisplayName("M08 §5 · a child-first loader still takes java.* and the shared API from its parent")
    void childFirst_keepsSharedTypesParentFirst() throws Exception {
        Map<String, byte[]> pluginFiles = InMemoryCompiler.compile(Map.of(
                        Formatters.sourcePath("com.acme.plugin.HelloGreeter"),
                        PLUGIN,
                        Formatters.sourcePath(Formatters.NAME),
                        formatterSource()))
                .classes();
        ClassLoader plugin = new ChildFirstClassLoader("plugin", pluginFiles, host, List.of(SHARED_API));

        Object greeter = plugin.loadClass("com.acme.plugin.HelloGreeter")
                .getDeclaredConstructor()
                .newInstance();

        assertThat(plugin.loadClass("java.lang.String")).isSameAs(String.class);
        assertThat(plugin.loadClass(SHARED_API + "Greeter")).isSameAs(Greeter.class);
        assertThat(greeter).isInstanceOf(Greeter.class);
        assertThat(((Greeter) greeter).greet("Ana")).isEqualTo("hello Ana from 2.0-plugin");
    }

    @Test
    @DisplayName("M08 §5 · defineClass refuses a java.* name")
    void defineClass_refusesJavaPackages() {
        byte[] bytes = ClassFile.of().build(ClassDesc.of("java.lang.Evil"), builder -> {});
        ClassLoader loader = new InMemoryClassLoader("plugin", Map.of("java.lang.Evil", bytes), appLoader());

        assertThatThrownBy(() -> loader.loadClass("java.lang.Evil"))
                .isInstanceOf(SecurityException.class)
                .hasMessage("Prohibited package name: java.lang");
    }

    @Test
    @DisplayName("M08 §5 · defining the same name twice in one loader throws LinkageError")
    void defineTwice_throwsLinkageError() throws Exception {
        InMemoryClassLoader plugin = new InMemoryClassLoader("plugin", Formatters.version("2.0"), appLoader());
        plugin.findClass(Formatters.NAME); // what a loadClass override without findLoadedClass would do twice

        assertThatThrownBy(() -> plugin.findClass(Formatters.NAME))
                .isInstanceOf(LinkageError.class)
                .hasMessageStartingWith("loader 'plugin' @")
                .hasMessageContaining("attempted duplicate class definition for com.acme.util.Formatter.");
    }

    @Test
    @DisplayName("M08 §5 · each loader subclass registers itself as parallel capable")
    void loaders_areParallelCapable() {
        assertThat(host.isRegisteredAsParallelCapable()).isTrue();
        assertThat(new ChildFirstClassLoader("plugin", Map.of(), host, List.of()).isRegisteredAsParallelCapable())
                .isTrue();
    }

    private static String formatterSource() {
        return """
                package com.acme.util;

                public class Formatter {
                    public static String version() {
                        return "2.0-plugin";
                    }
                }
                """;
    }

    private static ClassLoader appLoader() {
        return CustomLoaderTest.class.getClassLoader();
    }
}
