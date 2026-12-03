package dev.interview.jvm.m08.s05;

// A service interface owned by the host: plugins implement it and list their implementation in
// META-INF/services/dev.interview.jvm.m08.s05.Greeter, so ServiceLoader can find it.
public interface Greeter {

    String greet(String name);
}
