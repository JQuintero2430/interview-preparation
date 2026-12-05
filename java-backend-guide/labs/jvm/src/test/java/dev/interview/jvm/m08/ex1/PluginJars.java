package dev.interview.jvm.m08.ex1;

import dev.interview.jvm.m08.ex1.api.Plugin;
import dev.interview.jvm.support.InMemoryCompiler;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

// Builds the plugin JARs of Ex08.1: sources compiled in memory against the shared API, packed with java.util.jar,
// and a manifest whose Plugin-Class attribute names the entry class.
final class PluginJars {

    static final String FORMATTER = "com.acme.util.Formatter";
    static final String UPPER = "com.acme.upper.UpperPlugin";
    static final String REVERSE = "com.acme.reverse.ReversePlugin";
    static final String BROKEN = "com.acme.broken.BrokenPlugin";
    static final String NOT_A_PLUGIN = "com.acme.odd.NotAPlugin";

    private PluginJars() {}

    // Plugin "upper": Formatter v1, and an entry class that upper-cases its input.
    static Path upper(Path dir) {
        return write(dir.resolve("upper.jar"), UPPER, Map.of(FORMATTER, formatter("v1"), UPPER, """
                        package com.acme.upper;

                        import com.acme.util.Formatter;
                        import dev.interview.jvm.m08.ex1.api.Plugin;

                        public final class UpperPlugin implements Plugin {
                            @Override
                            public String transform(String input) {
                                return Formatter.format(input.toUpperCase());
                            }
                        }
                        """));
    }

    // Plugin "reverse": Formatter v2, a different version of the same class name.
    static Path reverse(Path dir) {
        return write(dir.resolve("reverse.jar"), REVERSE, Map.of(FORMATTER, formatter("v2"), REVERSE, """
                        package com.acme.reverse;

                        import com.acme.util.Formatter;
                        import dev.interview.jvm.m08.ex1.api.Plugin;

                        public final class ReversePlugin implements Plugin {
                            @Override
                            public String transform(String input) {
                                return Formatter.format(new StringBuilder(input).reverse().toString());
                            }
                        }
                        """));
    }

    // A plugin whose static initializer throws, as one that reads a missing licence key would.
    static Path broken(Path dir) {
        return write(dir.resolve("broken.jar"), BROKEN, Map.of(BROKEN, """
                package com.acme.broken;

                import dev.interview.jvm.m08.ex1.api.Plugin;

                public final class BrokenPlugin implements Plugin {
                    private static final String KEY = requireKey();

                    private static String requireKey() {
                        throw new IllegalStateException("licence key missing");
                    }

                    @Override
                    public String transform(String input) {
                        return KEY + input;
                    }
                }
                """));
    }

    // A JAR whose entry class does not implement Plugin.
    static Path notAPlugin(Path dir) {
        return write(dir.resolve("odd.jar"), NOT_A_PLUGIN, Map.of(NOT_A_PLUGIN, """
                package com.acme.odd;

                public final class NotAPlugin {}
                """));
    }

    // A JAR with classes but no Plugin-Class attribute.
    static Path withoutEntryClass(Path dir) {
        return write(dir.resolve("nameless.jar"), null, Map.of(FORMATTER, formatter("v3")));
    }

    private static String formatter(String version) {
        return """
                package com.acme.util;

                public final class Formatter {
                    public static String format(String text) {
                        return "%s:" + text;
                    }
                }
                """.formatted(version);
    }

    private static Path write(Path jar, String entryClass, Map<String, String> sources) {
        Map<String, String> byPath = new HashMap<>();
        sources.forEach((name, text) -> byPath.put(name.replace('.', '/'), text));
        InMemoryCompiler.Result compiled = InMemoryCompiler.compile(byPath, "-classpath", apiRoot());
        if (!compiled.success()) {
            throw new IllegalStateException("plugin sources do not compile: " + compiled.diagnostics());
        }
        try (OutputStream file = Files.newOutputStream(jar);
                JarOutputStream out = new JarOutputStream(file, manifest(entryClass))) {
            for (Map.Entry<String, byte[]> entry : compiled.classes().entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey().replace('.', '/') + ".class"));
                out.write(entry.getValue());
                out.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return jar;
    }

    private static Manifest manifest(String entryClass) {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (entryClass != null) {
            manifest.getMainAttributes().putValue("Plugin-Class", entryClass);
        }
        return manifest;
    }

    // The class-path root that holds the shared API, so javac can resolve Plugin.
    private static String apiRoot() {
        try {
            return Path.of(Plugin.class
                            .getProtectionDomain()
                            .getCodeSource()
                            .getLocation()
                            .toURI())
                    .toString();
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
