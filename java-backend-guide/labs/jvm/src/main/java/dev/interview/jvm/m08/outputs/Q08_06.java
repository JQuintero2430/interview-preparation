package dev.interview.jvm.m08.outputs;

import java.lang.instrument.Instrumentation;

// Q08.06: prints the shallow size HotSpot reports for four objects. Start it with -javaagent naming this class as
// the agent (Premain-Class), so the JVM calls premain first and hands over the Instrumentation instance; run it once
// with the default header and once with -XX:+UseCompactObjectHeaders.
public final class Q08_06 {

    private static volatile Instrumentation instrumentation;

    private Q08_06() {}

    record TwoInts(int first, int second) {}

    public static void premain(String arguments, Instrumentation instrumentation) {
        Q08_06.instrumentation = instrumentation;
    }

    static long sizeOf(Object object) {
        Instrumentation current = instrumentation;
        if (current == null) {
            throw new IllegalStateException("start the JVM with -javaagent naming " + Q08_06.class.getName());
        }
        return current.getObjectSize(object);
    }

    public static void main(String[] args) {
        System.out.println("new Object(): " + sizeOf(new Object()));
        System.out.println("Long: " + sizeOf(Long.valueOf(1_000_000L)));
        System.out.println("int[3]: " + sizeOf(new int[3]));
        System.out.println("TwoInts: " + sizeOf(new TwoInts(1, 2)));
    }
}
