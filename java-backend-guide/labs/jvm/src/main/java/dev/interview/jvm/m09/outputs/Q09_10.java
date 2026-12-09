package dev.interview.jvm.m09.outputs;

import dev.interview.jvm.m09.s04.RunningCollector;

// Q09.10: the same program under four sets of start-up options; which collector does each JVM run?
public final class Q09_10 {

    private Q09_10() {}

    public static void main(String[] args) {
        System.out.println("processors: " + Runtime.getRuntime().availableProcessors());
        System.out.println("collector: " + RunningCollector.current());
    }
}
