package dev.interview.jvm.m09.s05;

// Child-JVM main: allocates arrays and drops each one at once.
// Arguments: "bytes" (byte[], a primitive array) or "objects" (Object[]), the array length, the number of arrays.
public final class HumongousProbe {

    private static volatile Object sink;

    private HumongousProbe() {}

    public static void main(String[] args) {
        boolean primitive = args[0].equals("bytes");
        int length = Integer.parseInt(args[1]);
        int count = Integer.parseInt(args[2]);
        for (int i = 0; i < count; i++) {
            sink = primitive ? new byte[length] : new Object[length];
        }
        System.out.println("allocated=" + count);
    }
}
