package dev.interview.jvm.m08.s03;

// A small value object: 12-byte header + two longs = 28 bytes, padded to 32 in the default layout (§2).
public record Point(long x, long y) {

    long sum() {
        return x + y;
    }
}
