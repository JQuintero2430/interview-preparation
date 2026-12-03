package dev.interview.jvm.m08.s02;

import java.util.Arrays;

// HotSpot's shallow-size arithmetic on a 64-bit platform: a header, the fields (or an array's length and elements),
// then padding up to the object alignment. It counts bytes, not where each field sits, which is all a footprint
// estimate needs. ObjectSizesTest checks it against Instrumentation.getObjectSize in child JVMs.
public record ObjectLayout(int headerBytes, int referenceBytes, int alignmentBytes) {

    // Mark word (8 bytes) + compressed class pointer (4 bytes); compressed oops; ObjectAlignmentInBytes = 8.
    public static final ObjectLayout DEFAULT = new ObjectLayout(12, 4, 8);

    // -XX:+UseCompactObjectHeaders: the class pointer lives inside the 8-byte mark word.
    public static final ObjectLayout COMPACT_HEADERS = new ObjectLayout(8, 4, 8);

    // -XX:-UseCompressedOops, or a heap too large for them: every reference takes 8 bytes.
    public static final ObjectLayout UNCOMPRESSED_OOPS = new ObjectLayout(12, 8, 8);

    private static final int ARRAY_LENGTH_BYTES = 4;

    public long instanceSize(FieldType... fields) {
        long payload = Arrays.stream(fields).mapToLong(this::bytes).sum();
        return alignUp(headerBytes + payload);
    }

    public long arraySize(FieldType component, int length) {
        return alignUp(headerBytes + ARRAY_LENGTH_BYTES + (long) length * bytes(component));
    }

    private long bytes(FieldType type) {
        return type == FieldType.REFERENCE ? referenceBytes : type.bytes();
    }

    private long alignUp(long size) {
        return (size + alignmentBytes - 1) / alignmentBytes * alignmentBytes;
    }
}
