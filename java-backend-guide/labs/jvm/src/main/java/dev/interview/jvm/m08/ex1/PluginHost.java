package dev.interview.jvm.m08.ex1;

import dev.interview.jvm.m08.ex1.api.Plugin;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Loads each plugin JAR in its own PluginClassLoader and keeps exactly one reference per plugin: the entry in
// `plugins`. Removing that entry and closing the loader is all unloading has to do, because nothing else in
// the host points at a plugin object, class or loader.
public final class PluginHost {

    private final Map<String, LoadedPlugin> plugins = new ConcurrentHashMap<>();

    // Loads (or redeploys) a plugin. The new version replaces the old one only once it has loaded, so a
    // failed redeploy leaves the running version in place; the replaced version's loader is then closed.
    public Plugin load(String id, Path jar) {
        LoadedPlugin loaded = loadIsolated(id, jar);
        Optional.ofNullable(plugins.put(id, loaded)).ifPresent(LoadedPlugin::close);
        return loaded.plugin();
    }

    public Plugin plugin(String id) {
        return Optional.ofNullable(plugins.get(id))
                .map(LoadedPlugin::plugin)
                .orElseThrow(() -> new NoSuchElementException("no plugin '" + id + "'"));
    }

    public Set<String> ids() {
        return Set.copyOf(plugins.keySet());
    }

    public void unload(String id) {
        Optional.ofNullable(plugins.remove(id)).ifPresent(LoadedPlugin::close);
    }

    // Everything that can fail happens here, before the host keeps any reference: on failure the new loader is
    // closed and dropped, and the report carries the plugin id and the original problem.
    private static LoadedPlugin loadIsolated(String id, Path jar) {
        PluginClassLoader loader = new PluginClassLoader(id, jar);
        try {
            return new LoadedPlugin(instantiate(loader, PluginJar.entryClass(jar)), loader);
        } catch (IOException | ReflectiveOperationException | LinkageError | RuntimeException e) {
            PluginLoadException failure = new PluginLoadException(id, reason(e));
            closeAfterFailure(loader, failure);
            throw failure;
        }
    }

    // Class.forName with initialize = true runs the static initializer here, inside the host's error handling,
    // instead of at the plugin's first call.
    private static Plugin instantiate(ClassLoader loader, String entryClass) throws ReflectiveOperationException {
        Class<?> type = Class.forName(entryClass, true, loader);
        return type.asSubclass(Plugin.class).getDeclaredConstructor().newInstance();
    }

    // The JVM wraps an initializer's exception in ExceptionInInitializerError and reflection wraps a
    // constructor's in InvocationTargetException; the report names the original problem.
    private static Throwable reason(Throwable failure) {
        return switch (failure) {
            case ExceptionInInitializerError e when e.getCause() != null -> e.getCause();
            case InvocationTargetException e when e.getCause() != null -> e.getCause();
            default -> failure;
        };
    }

    private static void close(PluginClassLoader loader) {
        try {
            loader.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void closeAfterFailure(PluginClassLoader loader, PluginLoadException failure) {
        try {
            loader.close();
        } catch (IOException e) {
            failure.addSuppressed(e);
        }
    }

    private record LoadedPlugin(Plugin plugin, PluginClassLoader loader) {

        void close() {
            PluginHost.close(loader);
        }
    }
}
