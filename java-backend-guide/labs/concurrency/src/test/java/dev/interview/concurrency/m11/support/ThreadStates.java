package dev.interview.concurrency.m11.support;

import java.time.Duration;
import java.util.concurrent.locks.LockSupport;

// Waits, with a deadline, until another thread is where a test needs it. No API signals "this thread is now
// blocked", so the only option is to poll getState() (or the stack) with short timed parks (M11 §3). Read-only
// after SEC-M11-03: §4, §6, §7 and the exercises reuse it instead of sleeping.
public final class ThreadStates {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

    private static final long POLL_NANOS = Duration.ofMillis(1).toNanos();

    private ThreadStates() {}

    public static void awaitState(Thread thread, Thread.State expected) {
        awaitState(thread, expected, DEFAULT_TIMEOUT);
    }

    public static void awaitState(Thread thread, Thread.State expected, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (thread.getState() != expected) {
            failIfLate(deadline, thread, "state " + expected);
            LockSupport.parkNanos(POLL_NANOS);
        }
    }

    // WAITING or TIMED_WAITING: the thread called wait, join, sleep or park, with or without a timeout.
    public static void awaitWaiting(Thread thread) {
        long deadline = System.nanoTime() + DEFAULT_TIMEOUT.toNanos();
        while (!isWaiting(thread.getState())) {
            failIfLate(deadline, thread, "WAITING or TIMED_WAITING");
            LockSupport.parkNanos(POLL_NANOS);
        }
    }

    // The thread is executing a native method, for example blocked in the operating system on a socket. Its state
    // stays RUNNABLE before and during the call, so only the stack shows that it got there.
    public static void awaitInNative(Thread thread) {
        long deadline = System.nanoTime() + DEFAULT_TIMEOUT.toNanos();
        while (!inNative(thread)) {
            failIfLate(deadline, thread, "a native method");
            LockSupport.parkNanos(POLL_NANOS);
        }
    }

    private static boolean isWaiting(Thread.State state) {
        return state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING;
    }

    private static boolean inNative(Thread thread) {
        StackTraceElement[] stack = thread.getStackTrace();
        return stack.length > 0 && stack[0].isNativeMethod();
    }

    private static void failIfLate(long deadline, Thread thread, String target) {
        if (System.nanoTime() - deadline > 0) {
            throw new IllegalStateException(
                    thread.getName() + " did not reach " + target + "; it is " + thread.getState());
        }
    }
}
