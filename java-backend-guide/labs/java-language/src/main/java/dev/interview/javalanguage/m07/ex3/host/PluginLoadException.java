package dev.interview.javalanguage.m07.ex3.host;

import java.nio.file.Path;

// A plugin directory that cannot become a layer: a missing module, a split package, a conflict in resolution.
// The module system's exception stays as the cause, because its message names the modules and the package.
public final class PluginLoadException extends RuntimeException {

    private final transient Path directory;

    public PluginLoadException(Path directory, Throwable cause) {
        super("cannot load plugin directory " + directory + ": " + cause.getMessage(), cause);
        this.directory = directory;
    }

    public Path directory() {
        return directory;
    }
}
