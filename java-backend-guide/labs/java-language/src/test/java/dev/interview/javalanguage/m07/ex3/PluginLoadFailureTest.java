package dev.interview.javalanguage.m07.ex3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.lang.module.FindException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Criterion (6): a plugin directory the module system rejects becomes a PluginLoadException with the cause kept.
class PluginLoadFailureTest {

    private static final String EXCEPTION = PluginLab.HOST_PACKAGE + ".PluginLoadException";

    @TempDir
    Path dir;

    @Test
    @DisplayName("Ex07.3 · (6) a split package in a plugin directory is a PluginLoadException caused by"
            + " LayerInstantiationException")
    void splitPackage() throws Throwable {
        PluginLab lab = new PluginLab(dir);
        Path limit = lab.plugin("limit", "2.0");
        Path shaded = lab.plugin("shaded", "1.0");

        assertThatThrownBy(() -> lab.loadChecks(limit, shaded))
                .satisfies(e -> assertThat(e.getClass().getName()).isEqualTo(EXCEPTION))
                .hasMessageContaining("cannot load plugin directory " + shaded)
                .cause()
                .isInstanceOf(LayerInstantiationException.class)
                .hasMessage("Package text.format in more than one module");
        assertThat(PluginLab.invoke(lab.loadChecks(limit), "modules").toString())
                .isEqualTo("[plugin.limit]");
    }

    @Test
    @DisplayName("Ex07.3 · (6) a plugin directory without its helper is a PluginLoadException caused by FindException")
    void missingModule() throws Throwable {
        PluginLab lab = new PluginLab(dir);
        Path limit = lab.plugin("limit", "2.0");
        deleteTree(limit.resolve("text.format"));

        assertThatThrownBy(() -> lab.loadChecks(limit))
                .satisfies(e -> assertThat(e.getClass().getName()).isEqualTo(EXCEPTION))
                .satisfies(e -> assertThat(PluginLab.invoke(e, "directory")).isEqualTo(limit))
                .cause()
                .isInstanceOf(FindException.class)
                .hasMessage("Module text.format not found, required by plugin.limit");
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        }
    }
}
