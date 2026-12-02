package dev.interview.javalanguage.m07.ex3.host;

import dev.interview.javalanguage.m07.ex3.api.Plugin;
import dev.interview.javalanguage.m07.ex3.model.Order;
import dev.interview.javalanguage.m07.ex3.model.Verdict;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

// The host application: loads order-check plugins in layers below its own, runs them in a stable order, and shows
// a plugin's private settings when the plugin opened its package to the host.
public final class OrderChecks {

    private final List<LoadedPlugin<Plugin>> plugins;

    private OrderChecks(List<LoadedPlugin<Plugin>> plugins) {
        this.plugins = plugins;
    }

    public static OrderChecks load(List<Path> pluginDirectories) {
        // Inside a layer the host's module knows its layer; on the class path getLayer() is null.
        ModuleLayer hostLayer =
                Objects.requireNonNullElse(OrderChecks.class.getModule().getLayer(), ModuleLayer.boot());
        return new OrderChecks(new PluginHost<>(hostLayer, Plugin.class).load(pluginDirectories));
    }

    public List<String> modules() {
        return plugins.stream().map(LoadedPlugin::module).toList();
    }

    public List<LoadedPlugin<Plugin>> plugins() {
        return plugins;
    }

    public List<Verdict> check(Order order) {
        return plugins.stream().map(plugin -> plugin.instance().check(order)).toList();
    }

    public Map<String, Object> settings(String module) {
        return ConfigInspector.privateFields(find(module).instance());
    }

    private LoadedPlugin<Plugin> find(String module) {
        return plugins.stream()
                .filter(plugin -> plugin.module().equals(module))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no plugin module " + module));
    }
}
