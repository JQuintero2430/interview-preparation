package dev.interview.jvm.m08.ex1;

import dev.interview.jvm.m08.ex1.api.Plugin;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

// One loader per plugin JAR. The parent is the platform loader, so the inherited loadClass (per-name lock,
// findLoadedClass, parent first) serves java.* and the other JDK classes. Everything else reaches findClass,
// the delegation hook: the shared API comes from the host, the plugin's own classes come first, and the host
// is the fallback for anything the JAR does not contain.
public final class PluginClassLoader extends URLClassLoader {

    static {
        registerAsParallelCapable();
    }

    private static final String SHARED_API = Plugin.class.getPackageName() + ".";

    private final ClassLoader host = Plugin.class.getClassLoader();

    public PluginClassLoader(String pluginId, Path jar) {
        super("plugin-" + pluginId, new URL[] {toUrl(jar)}, ClassLoader.getPlatformClassLoader());
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        if (name.startsWith(SHARED_API)) {
            return host.loadClass(name);
        }
        try {
            return super.findClass(name);
        } catch (ClassNotFoundException notInPlugin) {
            return host.loadClass(name);
        }
    }

    private static URL toUrl(Path jar) {
        try {
            return jar.toUri().toURL();
        } catch (MalformedURLException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
