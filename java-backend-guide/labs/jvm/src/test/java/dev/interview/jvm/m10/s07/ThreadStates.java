package dev.interview.jvm.m10.s07;

import java.time.Duration;
import java.util.concurrent.locks.LockSupport;

// Waits until a thread reaches a state, so a child main prints its ready line only after every thread it built is
// where the test expects it. Polling with a deadline is the only option: no API signals "this thread is now
// blocked".
final class ThreadStates {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private ThreadStates() {}

    static void await(Thread thread, Thread.State expected) {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (thread.getState() != expected) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException(
                        thread.getName() + " is " + thread.getState() + ", expected " + expected);
            }
            LockSupport.parkNanos(Duration.ofMillis(5).toNanos());
        }
    }

    static void awaitFrame(Thread thread, String className, String methodName) {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (!inFrame(thread, className, methodName)) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException(thread.getName() + " never reached " + className + "." + methodName);
            }
            LockSupport.parkNanos(Duration.ofMillis(5).toNanos());
        }
    }

    private static boolean inFrame(Thread thread, String className, String methodName) {
        for (StackTraceElement frame : thread.getStackTrace()) {
            if (frame.getClassName().equals(className) && frame.getMethodName().equals(methodName)) {
                return true;
            }
        }
        return false;
    }
}
