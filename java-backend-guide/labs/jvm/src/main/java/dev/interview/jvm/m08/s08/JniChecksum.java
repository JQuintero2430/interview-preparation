package dev.interview.jvm.m08.s08;

// The JNI shape of a native call: the Java side only declares the method; its body is a C function named
// Java_dev_interview_jvm_m08_s08_JniChecksum_checksum in a library that System.loadLibrary("checksum") would load.
// The lab ships no such library, so the class shows what javac emits and what happens when nothing is bound.
public final class JniChecksum {

    public static final String LIBRARY = "checksum";

    private JniChecksum() {}

    public static native int checksum(byte[] data);

    public static void loadLibrary() {
        System.loadLibrary(LIBRARY);
    }
}
