package dev.interview.jvm.m08.ex1;

// A plugin could not be loaded. The message names the plugin and the underlying problem, and the cause is
// that problem itself, not the ExceptionInInitializerError or InvocationTargetException that wrapped it.
public final class PluginLoadException extends RuntimeException {

    private final String pluginId;

    public PluginLoadException(String pluginId, Throwable cause) {
        super("plugin '" + pluginId + "' failed to load: " + cause, cause);
        this.pluginId = pluginId;
    }

    public String pluginId() {
        return pluginId;
    }
}
