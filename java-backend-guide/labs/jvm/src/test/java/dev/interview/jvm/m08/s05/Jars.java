package dev.interview.jvm.m08.s05;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

// Writes a JAR from class files (binary name -> bytes) plus extra resources (path -> text), for the §5 tests.
final class Jars {

    private Jars() {}

    static Path write(Path jar, Map<String, byte[]> classFiles, Map<String, String> resources) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        classFiles.forEach((name, bytes) -> entries.put(name.replace('.', '/') + ".class", bytes));
        resources.forEach((path, text) -> entries.put(path, text.getBytes()));
        try (OutputStream file = Files.newOutputStream(jar);
                JarOutputStream out = new JarOutputStream(file)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }
}
