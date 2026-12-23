package dev.interview.concurrency.m12.s06;

import java.lang.reflect.Field;
import sun.misc.Unsafe;

// Child-JVM main for UnsafeWarningTest: the pre-Java 9 way to CAS a field, through sun.misc.Unsafe. Prints one
// "cas=<result> value=<field>" line, or lets the exception end the JVM.
public final class UnsafeCasProbe {

    private volatile int value;

    @SuppressWarnings("removal")
    public static void main(String[] args) throws ReflectiveOperationException {
        Field theUnsafe = Unsafe.class.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Unsafe unsafe = (Unsafe) theUnsafe.get(null);
        long offset = unsafe.objectFieldOffset(UnsafeCasProbe.class.getDeclaredField("value"));
        UnsafeCasProbe probe = new UnsafeCasProbe();
        boolean swapped = unsafe.compareAndSwapInt(probe, offset, 0, 1);
        System.out.println("cas=" + swapped + " value=" + probe.value);
    }
}
