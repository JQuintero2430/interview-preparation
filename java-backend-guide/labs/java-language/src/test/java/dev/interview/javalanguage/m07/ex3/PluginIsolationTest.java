package dev.interview.javalanguage.m07.ex3;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.module.ModuleDescriptor;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Criterion (4): two versions of one helper module, side by side in two plugin layers.
class PluginIsolationTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("Ex07.3 · (4) each plugin runs against the version of text.format in its own directory")
    void eachPluginSeesItsOwnHelper() throws Throwable {
        PluginLab lab = new PluginLab(dir);
        Object checks = lab.loadChecks(lab.plugin("blocklist", "1.0"), lab.plugin("limit", "2.0"));

        assertThat(PluginLab.invoke(checks, "check", lab.newOrder("ORD-7", 12_000))
                        .toString())
                .isEqualTo("[Verdict[plugin=blocklist, accepted=true, reason=allowed EUR 120.00],"
                        + " Verdict[plugin=limit, accepted=true, reason=within 500.00 EUR]]");
    }

    @Test
    @DisplayName(
            "Ex07.3 · (4) the two text.format modules are distinct modules, classes and loaders; the host has none")
    void twoVersionsSideBySide() throws Throwable {
        PluginLab lab = new PluginLab(dir);
        Object checks = lab.loadChecks(lab.plugin("blocklist", "1.0"), lab.plugin("limit", "2.0"));
        List<?> plugins = (List<?>) PluginLab.invoke(checks, "plugins");
        ModuleLayer blocklist = (ModuleLayer) PluginLab.invoke(plugins.get(0), "layer");
        ModuleLayer limit = (ModuleLayer) PluginLab.invoke(plugins.get(1), "layer");
        Module v1 = blocklist.findModule("text.format").orElseThrow();
        Module v2 = limit.findModule("text.format").orElseThrow();

        assertThat(v1.getDescriptor().version())
                .map(ModuleDescriptor.Version::toString)
                .hasValue("1.0");
        assertThat(v2.getDescriptor().version())
                .map(ModuleDescriptor.Version::toString)
                .hasValue("2.0");
        assertThat(v1).isNotSameAs(v2);
        assertThat(v1.getClassLoader()).isNotSameAs(v2.getClassLoader());
        assertThat(blocklist.findLoader("text.format").loadClass("text.format.Formats"))
                .isNotSameAs(limit.findLoader("text.format").loadClass("text.format.Formats"));
        assertThat(lab.hostLayer().findModule("text.format")).isEmpty();
    }
}
