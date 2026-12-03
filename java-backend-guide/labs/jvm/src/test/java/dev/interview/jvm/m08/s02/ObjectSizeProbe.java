package dev.interview.jvm.m08.s02;

import dev.interview.jvm.support.AgentJar.SizeAgent;
import java.util.LinkedHashMap;
import java.util.Map;

// Run in a child JVM started with the AgentJar agent: prints "name=bytes" for each sample, the shallow size that
// Instrumentation.getObjectSize reports under that JVM's header and pointer settings.
public final class ObjectSizeProbe {

    private ObjectSizeProbe() {}

    record TwoInts(int first, int second) {}

    static final class LongField {
        long value;
    }

    static final class BoxedLongField {
        Long value;
    }

    // Declared byte, long, byte: laid out in declaration order this would need 32 bytes.
    static final class ByteLongByte {
        byte first;
        long middle;
        byte last;
    }

    static final class OneBoolean {
        boolean flag;
    }

    static Map<String, Object> samples() {
        Map<String, Object> samples = new LinkedHashMap<>();
        samples.put("Object", new Object());
        samples.put("Integer", Integer.valueOf(1_000_000));
        samples.put("Long", Long.valueOf(1_000_000L));
        samples.put("TwoInts", new TwoInts(1, 2));
        samples.put("LongField", new LongField());
        samples.put("BoxedLongField", new BoxedLongField());
        samples.put("ByteLongByte", new ByteLongByte());
        samples.put("OneBoolean", new OneBoolean());
        samples.put("int[0]", new int[0]);
        samples.put("int[3]", new int[3]);
        samples.put("byte[1]", new byte[1]);
        samples.put("long[1]", new long[1]);
        samples.put("boolean[64]", new boolean[64]);
        samples.put("Object[4]", new Object[4]);
        return samples;
    }

    public static void main(String[] args) {
        samples().forEach((name, sample) -> System.out.println(name + "=" + SizeAgent.sizeOf(sample)));
    }
}
