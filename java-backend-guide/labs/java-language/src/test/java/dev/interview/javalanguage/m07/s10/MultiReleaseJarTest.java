package dev.interview.javalanguage.m07.s10;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// A multi-release JAR (JEP 238): one archive, a base entry, and versioned overrides under META-INF/versions/N.
class MultiReleaseJarTest {

    private static final String ENTRY = "app/runtime.txt";

    @TempDir
    Path dir;

    @Test
    @DisplayName("M07 §10 · a multi-release JAR serves the highest versioned entry not above the runtime version")
    void versionedEntry_chosenByRuntimeVersion() throws IOException {
        Path jar = multiReleaseJar();

        assertThat(read(jar, Runtime.version())).isEqualTo("17");
        assertThat(read(jar, Runtime.Version.parse("11"))).isEqualTo("base");
        assertThat(read(jar, Runtime.Version.parse("27"))).isEqualTo("27");
    }

    @Test
    @DisplayName("M07 §10 · new JarFile(file) reads the base entry; a class loader reads the versioned one")
    void plainJarFile_readsBase_classLoaderReadsVersioned() throws IOException {
        Path jar = multiReleaseJar();

        try (var plain = new JarFile(jar.toFile());
                var loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null)) {
            assertThat(text(plain.getInputStream(plain.getEntry(ENTRY)).readAllBytes()))
                    .isEqualTo("base");
            assertThat(text(loader.getResourceAsStream(ENTRY).readAllBytes())).isEqualTo("17");
            assertThat(loader.getResource(ENTRY).toString()).endsWith("!/META-INF/versions/17/" + ENTRY);
        }
    }

    private Path multiReleaseJar() throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MULTI_RELEASE, "true");
        Path jar = dir.resolve("mr.jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
            put(out, ENTRY, "base");
            put(out, "META-INF/versions/17/" + ENTRY, "17");
            put(out, "META-INF/versions/27/" + ENTRY, "27");
        }
        return jar;
    }

    private static void put(JarOutputStream out, String name, String content) throws IOException {
        out.putNextEntry(new JarEntry(name));
        out.write(content.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    private static String read(Path jar, Runtime.Version version) throws IOException {
        try (var file = new JarFile(jar.toFile(), true, ZipFile.OPEN_READ, version)) {
            return text(file.getInputStream(file.getEntry(ENTRY)).readAllBytes());
        }
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
