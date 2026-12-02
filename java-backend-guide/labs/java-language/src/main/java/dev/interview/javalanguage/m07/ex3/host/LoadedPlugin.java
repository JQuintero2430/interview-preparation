package dev.interview.javalanguage.m07.ex3.host;

// A plugin instance with the module it came from and the layer that module was defined in.
public record LoadedPlugin<S>(String module, S instance, ModuleLayer layer) {}
