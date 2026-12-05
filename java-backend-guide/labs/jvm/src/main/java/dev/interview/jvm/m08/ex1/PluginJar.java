package dev.interview.jvm.m08.ex1;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

// Reads the entry class a plugin JAR declares in its manifest (Plugin-Class: com.acme.upper.UpperPlugin).
final class PluginJar {

    static final String ENTRY_ATTRIBUTE = "Plugin-Class";

    private PluginJar() {}

    static String entryClass(Path jar) throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            return Optional.ofNullable(file.getManifest())
                    .map(Manifest::getMainAttributes)
                    .map(attributes -> attributes.getValue(ENTRY_ATTRIBUTE))
                    .orElseThrow(() -> new IllegalArgumentException(
                            "no " + ENTRY_ATTRIBUTE + " attribute in " + jar.getFileName()));
        }
    }
}
