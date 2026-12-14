package dev.interview.jvm.m10.outputs;

import java.util.stream.IntStream;

// Q10.08: a minimal start-up (a stream pipeline, then "ready"); Q10OutputsTest runs it with -Xlog:startuptime to
// see how long the JVM's own creation takes compared with the whole run.
public final class Q10_08 {

    private Q10_08() {}

    public static void main(String[] args) {
        int warmed = IntStream.range(0, 1_000).map(i -> i % 7).sum();
        System.out.println("ready " + warmed);
    }
}
