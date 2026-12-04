package dev.interview.jvm.m08.s08;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

// Child-JVM main for NativeCrashTest: reinterpret (a restricted method) turns the NULL address into an 8-byte segment
// the JVM cannot check, and the read faults in native code. The child JVM dies; nothing here can catch it.
public final class NativeCrashProbe {

    private NativeCrashProbe() {}

    public static void main(String[] args) {
        MemorySegment nowhere = MemorySegment.NULL.reinterpret(8);
        System.out.println("reading address 0");
        try {
            System.out.println(nowhere.get(ValueLayout.JAVA_INT, 0));
        } catch (Throwable t) {
            System.out.println("caught " + t);
        } finally {
            System.out.println("finally ran");
        }
    }
}
