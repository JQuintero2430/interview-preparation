package dev.interview.jvm.m08.s05;

import dev.interview.jvm.support.InMemoryCompiler;
import java.util.Map;

// Two versions of one library class, compiled in memory, shared by the §5 tests.
final class Formatters {

    static final String NAME = "com.acme.util.Formatter";

    private Formatters() {}

    static Map<String, byte[]> version(String version) {
        String source = """
                package com.acme.util;

                public class Formatter {
                    public static String version() {
                        return "%s";
                    }
                }
                """.formatted(version);
        return InMemoryCompiler.compile(Map.of(sourcePath(NAME), source)).classes();
    }

    // javac requires a public class to be in a file whose path matches its package and name.
    static String sourcePath(String binaryName) {
        return binaryName.replace('.', '/');
    }

    static String versionOf(Class<?> formatter) throws ReflectiveOperationException {
        return (String) formatter.getMethod("version").invoke(null);
    }
}
