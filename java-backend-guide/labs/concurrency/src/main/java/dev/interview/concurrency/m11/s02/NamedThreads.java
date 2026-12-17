package dev.interview.concurrency.m11.s02;

import java.util.concurrent.ThreadFactory;

// Thread.Builder (final since Java 21): every property is chosen in one place before the thread exists (M11 §2).
public final class NamedThreads {

    private NamedThreads() {}

    // A user (non-daemon) thread: the JVM waits for it before the shutdown sequence begins.
    public static Thread startUserThread(String name, Runnable task) {
        return Thread.ofPlatform().name(name).daemon(false).start(task);
    }

    // A factory for daemon threads named prefix0, prefix1, ...: for background work the JVM may abandon at exit.
    public static ThreadFactory daemonFactory(String prefix) {
        return Thread.ofPlatform().name(prefix, 0).daemon(true).factory();
    }
}
