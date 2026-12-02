package dev.interview.javalanguage.m07.ex3.host;

import java.lang.module.Configuration;
import java.lang.module.FindException;
import java.lang.module.ModuleFinder;
import java.lang.module.ResolutionException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// Loads each plugin directory into its own child layer of the parent layer and finds the service providers in it.
// One layer per directory keeps plugins' private dependencies apart, so two plugins may bundle two versions of
// the same helper module. Every failure to build a layer becomes a PluginLoadException naming the directory.
public final class PluginHost<S> {

    private final ModuleLayer parent;
    private final Class<S> service;

    public PluginHost(ModuleLayer parent, Class<S> service) {
        this.parent = parent;
        this.service = service;
    }

    // All plugins of all directories, ordered by module name, then provider class: never by directory order.
    public List<LoadedPlugin<S>> load(List<Path> pluginDirectories) {
        Comparator<LoadedPlugin<S>> order = Comparator.comparing(LoadedPlugin::module);
        return pluginDirectories.stream()
                .flatMap(directory -> providers(defineLayer(directory)))
                .sorted(order.thenComparing(
                        plugin -> plugin.instance().getClass().getName()))
                .toList();
    }

    // Every module in the directory is a root, resolved against the parent's configuration, and all of them
    // are defined to one new class loader.
    private ModuleLayer defineLayer(Path directory) {
        try {
            ModuleFinder finder = ModuleFinder.of(directory);
            Configuration configuration = parent.configuration().resolve(finder, ModuleFinder.of(), roots(finder));
            return parent.defineModulesWithOneLoader(configuration, PluginHost.class.getClassLoader());
        } catch (FindException | ResolutionException | LayerInstantiationException e) {
            throw new PluginLoadException(directory, e);
        }
    }

    private static Set<String> roots(ModuleFinder finder) {
        return finder.findAll().stream()
                .map(reference -> reference.descriptor().name())
                .collect(Collectors.toSet());
    }

    // ServiceLoader searches the layer and its ancestors; keeping this layer's providers only means a provider
    // in a shared ancestor is not loaded once per plugin directory.
    private Stream<LoadedPlugin<S>> providers(ModuleLayer layer) {
        return ServiceLoader.load(layer, service).stream()
                .filter(provider -> provider.type().getModule().getLayer() == layer)
                .map(provider -> new LoadedPlugin<>(provider.type().getModule().getName(), provider.get(), layer));
    }
}
