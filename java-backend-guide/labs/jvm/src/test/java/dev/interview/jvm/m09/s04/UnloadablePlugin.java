package dev.interview.jvm.m09.s04;

// Loaded by UnloadProbe through its own class loader, so the only way this copy of the class goes away is unloading.
public final class UnloadablePlugin {

    static final byte[] STATE = new byte[1024];

    private UnloadablePlugin() {}
}
