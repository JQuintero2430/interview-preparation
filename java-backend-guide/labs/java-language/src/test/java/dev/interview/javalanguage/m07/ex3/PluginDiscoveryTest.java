package dev.interview.javalanguage.m07.ex3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m07.ex3.host.OrderChecks;
import java.lang.module.FindException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Criterion (1): ServiceLoader in child layers, uses/provides, stable order.
class PluginDiscoveryTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("Ex07.3 · (1) the host finds both plugins through ServiceLoader, each in its own child layer")
    void findsPluginsInChildLayers() throws Throwable {
        PluginLab lab = new PluginLab(dir);
        Object checks = lab.loadChecks(lab.plugin("blocklist", "1.0"), lab.plugin("limit", "2.0"));

        List<?> plugins = (List<?>) PluginLab.invoke(checks, "plugins");
        assertThat(plugins).hasSize(2);
        ModuleLayer first = (ModuleLayer) PluginLab.invoke(plugins.get(0), "layer");
        ModuleLayer second = (ModuleLayer) PluginLab.invoke(plugins.get(1), "layer");
        assertThat(first).isNotSameAs(second);
        assertThat(first.parents()).containsExactly(lab.hostLayer());
        assertThat(second.parents()).containsExactly(lab.hostLayer());
        assertThat(names(first)).containsExactlyInAnyOrder("plugin.blocklist", "text.format");
        assertThat(names(second)).containsExactlyInAnyOrder("plugin.limit", "text.format");
        assertThat(names(lab.hostLayer())).containsExactlyInAnyOrder("app.host", "app.api", "app.model");
    }

    @Test
    @DisplayName("Ex07.3 · (1) plugins are listed and run by module name, whatever the directory order")
    void stableOrder() throws Throwable {
        PluginLab lab = new PluginLab(dir);
        Path blocklist = lab.plugin("blocklist", "1.0");
        Path limit = lab.plugin("limit", "2.0");
        Object order = lab.newOrder("ORD-13", 70_000);

        for (Object checks : List.of(lab.loadChecks(blocklist, limit), lab.loadChecks(limit, blocklist))) {
            assertThat(PluginLab.invoke(checks, "modules")).isEqualTo(List.of("plugin.blocklist", "plugin.limit"));
            assertThat(PluginLab.invoke(checks, "check", order).toString())
                    .isEqualTo("[Verdict[plugin=blocklist, accepted=false, reason=blocked EUR 700.00],"
                            + " Verdict[plugin=limit, accepted=false, reason=over 500.00 EUR]]");
        }
    }

    @Test
    @DisplayName("Ex07.3 · (1) without uses in app.host, ServiceLoader refuses the lookup")
    void withoutUses_lookupFails() throws Throwable {
        var sources = PluginLab.hostWorkspace(dir);
        String info = "app.host/module-info.java";
        sources.write(info, Files.readString(sources.sourceRoot().resolve(info)).replaceAll("uses [^;]+;", ""));
        PluginLab lab = new PluginLab(dir, sources);
        Path limit = lab.plugin("limit", "2.0");

        assertThatThrownBy(() -> lab.loadChecks(limit))
                .isInstanceOf(ServiceConfigurationError.class)
                .hasMessageContaining("does not declare `uses`");
    }

    @Test
    @DisplayName("Ex07.3 · (1) the same host on the class path cannot load them: its parent layer has no app.api")
    void classPathHost_cannotLoad() {
        PluginLab lab = new PluginLab(dir);
        Path limit = lab.plugin("limit", "2.0");

        assertThat(OrderChecks.class.getModule().isNamed()).isFalse();
        assertThatThrownBy(() -> OrderChecks.load(List.of(limit)))
                .hasMessageContaining("cannot load plugin directory " + limit)
                .cause()
                .isInstanceOf(FindException.class)
                .hasMessage("Module app.api not found, required by plugin.limit");
    }

    private static List<String> names(ModuleLayer layer) {
        return layer.modules().stream().map(Module::getName).collect(Collectors.toList());
    }
}
