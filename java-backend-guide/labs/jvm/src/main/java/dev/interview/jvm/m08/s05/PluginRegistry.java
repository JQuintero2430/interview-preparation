package dev.interview.jvm.m08.s05;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// A registry that lives as long as the host's class loader. Anything a plugin registers here keeps the
// plugin's class, and therefore its class loader and every class it defined, reachable.
public final class PluginRegistry {

    private static final List<Object> LISTENERS = new CopyOnWriteArrayList<>();

    private PluginRegistry() {}

    public static void register(Object listener) {
        LISTENERS.add(listener);
    }

    public static void unregisterAll() {
        LISTENERS.clear();
    }
}
