package dev.interview.jvm.m10.outputs;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandles;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

// Q10.24: four programs, each run alone in its own JVM with the flags in its comment, each ending with an
// OutOfMemoryError that escapes main. The question is which message each one ends with: the heap is never the
// answer by default, and its size is irrelevant to three of the four.
public final class Q10_24 {

    private static final List<Object> KEPT = new ArrayList<>();

    private Q10_24() {}

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "responses" -> responses();
            case "tenants" -> tenants();
            case "frame" -> frame();
            case "export" -> export();
            default -> throw new IllegalArgumentException(args[0]);
        }
    }

    // A · java -Xmx32m: every response still in flight keeps a 1 MiB direct buffer.
    static void responses() {
        System.out.println("maxMemory=" + Runtime.getRuntime().maxMemory());
        while (true) {
            KEPT.add(ByteBuffer.allocateDirect(1024 * 1024));
        }
    }

    // B · java -Xmx512m -XX:MaxMetaspaceSize=24m: one generated class per tenant, kept for the life of the process.
    static void tenants() throws ReflectiveOperationException {
        byte[] template = classBytes(TenantRules.class);
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        while (true) {
            KEPT.add(lookup.defineHiddenClass(template, false).lookupClass());
        }
    }

    // C · java -Xmx3g: a frame whose header announces 0x7fffffff bytes (a corrupt or hostile length).
    static void frame() throws IOException {
        byte[] wire = {0x7f, (byte) 0xff, (byte) 0xff, (byte) 0xff};
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(wire));
        int length = in.readInt();
        byte[] payload = new byte[length];
        in.readFully(payload);
    }

    // D · java -Xmx128m: one export loads 200 MiB of row ids in a single array.
    static void export() {
        long[] rowIds = new long[25 * 1024 * 1024];
        KEPT.add(rowIds);
    }

    private static byte[] classBytes(Class<?> type) {
        String resource = type.getName().substring(type.getPackageName().length() + 1) + ".class";
        try (InputStream in = type.getResourceAsStream(resource)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // The template each tenant's class is defined from; every definition is a new class with its own metadata.
    static final class TenantRules {
        int discountPercent() {
            return 5;
        }
    }
}
