package dev.interview.jvm.m10.s06;

// Child main: asks for every thread's stack, the way a naive sampling profiler built on the Java API would.
// Thread.getAllStackTraces() is a VM operation (VM_ThreadDump), so each call is a safepoint the child's
// -Xlog:safepoint output shows by name.
public final class StackPollingProbe {

    static final int POLLS = 3;

    private StackPollingProbe() {}

    public static void main(String[] args) {
        for (int i = 0; i < POLLS; i++) {
            System.out.println("threads " + Thread.getAllStackTraces().size());
        }
    }
}
