package dev.interview.jvm.m08.s05;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Two JARs with the same class on one path: the first entry wins, and getResources shows every copy.
class ClasspathOrderTest {

    private static final String CLASS_FILE = Formatters.NAME.replace('.', '/') + ".class";

    @TempDir
    Path dir;

    @Test
    @DisplayName("M08 §5 · with two JARs holding the same class, the first on the path wins")
    void firstEntryWins() throws Exception {
        URL v1 = jar("formatter-1.0.jar", "1.0");
        URL v2 = jar("formatter-2.0.jar", "2.0");

        try (URLClassLoader oneTwo = new URLClassLoader(new URL[] {v1, v2}, appLoader());
                URLClassLoader twoOne = new URLClassLoader(new URL[] {v2, v1}, appLoader())) {
            assertThat(Formatters.versionOf(oneTwo.loadClass(Formatters.NAME))).isEqualTo("1.0");
            assertThat(Formatters.versionOf(twoOne.loadClass(Formatters.NAME))).isEqualTo("2.0");
        }
    }

    @Test
    @DisplayName("M08 §5 · getResources finds every copy of a duplicated class file")
    void getResources_findsEveryCopy() throws Exception {
        URL v1 = jar("formatter-1.0.jar", "1.0");
        URL v2 = jar("formatter-2.0.jar", "2.0");

        try (URLClassLoader loader = new URLClassLoader(new URL[] {v1, v2}, appLoader())) {
            List<URL> copies = Collections.list(loader.getResources(CLASS_FILE));

            assertThat(copies).hasSize(2);
            assertThat(copies.get(0).toString()).contains("formatter-1.0.jar!/" + CLASS_FILE);
            assertThat(copies.get(1).toString()).contains("formatter-2.0.jar!/" + CLASS_FILE);
        }
    }

    private URL jar(String fileName, String version) throws Exception {
        return Jars.write(dir.resolve(fileName), Formatters.version(version), Map.of())
                .toUri()
                .toURL();
    }

    private static ClassLoader appLoader() {
        return ClasspathOrderTest.class.getClassLoader();
    }
}
