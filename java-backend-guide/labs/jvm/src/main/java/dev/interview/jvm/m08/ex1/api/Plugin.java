package dev.interview.jvm.m08.ex1.api;

// The contract the host and every plugin share. It is loaded once, by the host's loader: each plugin loader
// delegates this package to the host, so an object a plugin returns is an instance of this very interface.
public interface Plugin {

    String transform(String input);
}
