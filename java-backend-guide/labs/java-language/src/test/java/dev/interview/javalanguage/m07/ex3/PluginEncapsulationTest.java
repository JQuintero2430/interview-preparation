package dev.interview.javalanguage.m07.ex3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m07.ex3.host.ConfigInspector;
import java.lang.reflect.InaccessibleObjectException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Criteria (2) and (3): what the host may see of a plugin, at compile time and through reflection.
class PluginEncapsulationTest {

    private static final String HOST_INFO = "app.host/module-info.java";

    @TempDir
    Path dir;

    @Test
    @DisplayName("Ex07.3 · (2) app.host cannot compile against a plugin's internal package, even when it reads it")
    void internalPackage_notVisibleToHost() throws Exception {
        PluginLab lab = new PluginLab(dir);
        Path blocklist = lab.plugin("blocklist", "1.0");
        var sources = lab.hostSources();
        String info = Files.readString(sources.sourceRoot().resolve(HOST_INFO));
        sources.write(
                HOST_INFO,
                info.replace(
                        "requires transitive app.api;", "requires transitive app.api; requires plugin.blocklist;"));

        assertThat(sources.compileModule("reads-only", "app.host", "-p", blocklist.toString())
                        .success())
                .isTrue();

        sources.write(
                "app.host/dev/interview/javalanguage/m07/ex3/host/Peek.java",
                "package dev.interview.javalanguage.m07.ex3.host;"
                        + " class Peek { Object type = plugin.blocklist.internal.BlocklistCheck.class; }");
        var peek = sources.compileModule("peek", "app.host", "-p", blocklist.toString());

        assertThat(peek.success()).isFalse();
        assertThat(peek.errorCodes()).containsExactly("compiler.err.package.not.visible");
    }

    @Test
    @DisplayName("Ex07.3 · (2) the host calls the internal provider through Plugin but cannot reflect on its class")
    void internalProvider_onlyThroughInterface() throws Throwable {
        PluginLab lab = new PluginLab(dir);
        Object checks = lab.loadChecks(lab.plugin("blocklist", "1.0"));
        Object instance = PluginLab.invoke(((List<?>) PluginLab.invoke(checks, "plugins")).getFirst(), "instance");

        assertThat(PluginLab.invoke(checks, "check", lab.newOrder("ORD-1", 1_000))
                        .toString())
                .isEqualTo("[Verdict[plugin=blocklist, accepted=true, reason=allowed EUR 10.00]]");
        assertThatThrownBy(() -> PluginLab.invoke(checks, "settings", "plugin.blocklist"))
                .isInstanceOf(InaccessibleObjectException.class)
                .hasMessageContaining(
                        "module plugin.blocklist does not \"opens plugin.blocklist.internal\" to module app.host");
        assertThatThrownBy(() -> instance.getClass().getMethod("name").invoke(instance))
                .isInstanceOf(IllegalAccessException.class)
                .hasMessageContaining("module plugin.blocklist does not export plugin.blocklist.internal");
    }

    @Test
    @DisplayName("Ex07.3 · (3) the host reads the opened plugin's private limit with setAccessible")
    void openedPackage_readableByHost() throws Throwable {
        PluginLab lab = new PluginLab(dir);
        Object checks = lab.loadChecks(lab.plugin("limit", "2.0"));
        Object instance = PluginLab.invoke(((List<?>) PluginLab.invoke(checks, "plugins")).getFirst(), "instance");
        Module plugin = instance.getClass().getModule();
        Module host = lab.hostLayer().findModule("app.host").orElseThrow();

        assertThat(PluginLab.invoke(checks, "settings", "plugin.limit")).isEqualTo(Map.of("limitCents", 50_000L));
        assertThat(plugin.isOpen("plugin.limit", host)).isTrue();
        assertThat(plugin.getDescriptor().exports()).isEmpty();
    }

    @Test
    @DisplayName("Ex07.3 · (3) the same inspector in another module is refused: the opens names app.host only")
    void openedPackage_refusedToOthers() throws Throwable {
        PluginLab lab = new PluginLab(dir);
        Object checks = lab.loadChecks(lab.plugin("limit", "2.0"));
        Object instance = PluginLab.invoke(((List<?>) PluginLab.invoke(checks, "plugins")).getFirst(), "instance");

        assertThat(ConfigInspector.class.getModule().isNamed()).isFalse();
        assertThat(instance.getClass().getModule().isOpen("plugin.limit", ConfigInspector.class.getModule()))
                .isFalse();
        assertThatThrownBy(() -> ConfigInspector.privateFields(instance))
                .isInstanceOf(InaccessibleObjectException.class)
                .hasMessageContaining("module plugin.limit does not \"opens plugin.limit\" to unnamed module");
    }
}
