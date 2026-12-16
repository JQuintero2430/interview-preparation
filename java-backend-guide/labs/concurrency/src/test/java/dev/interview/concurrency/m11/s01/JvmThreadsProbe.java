package dev.interview.concurrency.m11.s01;

import java.util.Comparator;

// Child-JVM main: lists the threads that exist while main runs, before the program starts any thread itself.
public final class JvmThreadsProbe {

    private JvmThreadsProbe() {}

    public static void main(String[] args) {
        Thread.getAllStackTraces().keySet().stream()
                .sorted(Comparator.comparing(Thread::getName))
                .forEach(thread -> System.out.println(thread.getName() + " daemon=" + thread.isDaemon()));
    }
}
