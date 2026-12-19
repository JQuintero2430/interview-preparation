package dev.interview.concurrency.m11.outputs;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.locks.LockSupport;

// Q11.07: the Thread.State each situation reports. Every thread is a daemon, so the JVM exits when main returns.
public final class Q11_07 {

    private Q11_07() {}

    interface Body {
        void run() throws Exception;
    }

    public static void main(String[] args) throws Exception {
        Object lock = new Object();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                Socket client = new Socket(server.getInetAddress(), server.getLocalPort());
                Socket accepted = server.accept()) {

            Thread sleeper = start("sleeper", () -> Thread.sleep(60_000));
            print(sleeper, untilParked(sleeper));

            Thread waiter = start("waiter", () -> {
                synchronized (lock) {
                    while (true) {
                        lock.wait(); // releases lock while it waits
                    }
                }
            });
            print(waiter, untilParked(waiter));

            synchronized (lock) { // free again: waiter released it in wait()
                Thread contender = start("contender", () -> {
                    synchronized (lock) {
                    }
                });
                print(contender, untilParked(contender));
            }

            Thread reader = start("reader", () -> accepted.getInputStream().read()); // client never writes
            print(reader, untilInNativeCode(reader));

            Thread finished = start("finished", () -> {});
            finished.join();
            print(finished, finished.getState());
        }
    }

    private static Thread start(String name, Body body) {
        return Thread.ofPlatform().name(name).daemon(true).start(() -> {
            try {
                body.run();
            } catch (Exception e) {
                // interrupted or socket closed: the scene is over
            }
        });
    }

    // Polls (at most 5 s) until the thread is no longer NEW or RUNNABLE, that is until it is parked somewhere.
    private static Thread.State untilParked(Thread thread) {
        long deadline = System.nanoTime() + 5_000_000_000L;
        Thread.State state = thread.getState();
        while (state == Thread.State.NEW || state == Thread.State.RUNNABLE) {
            failIfLate(deadline, thread);
            LockSupport.parkNanos(1_000_000);
            state = thread.getState();
        }
        return state;
    }

    // A thread blocked in the operating system stays RUNNABLE, so only its stack shows that it got there.
    private static Thread.State untilInNativeCode(Thread thread) {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!topFrameIsNative(thread)) {
            failIfLate(deadline, thread);
            LockSupport.parkNanos(1_000_000);
        }
        return thread.getState();
    }

    private static void failIfLate(long deadline, Thread thread) {
        if (System.nanoTime() - deadline > 0) {
            throw new IllegalStateException(thread.getName() + " did not get there in 5 s");
        }
    }

    private static boolean topFrameIsNative(Thread thread) {
        StackTraceElement[] stack = thread.getStackTrace();
        return stack.length > 0 && stack[0].isNativeMethod();
    }

    private static void print(Thread thread, Thread.State state) {
        System.out.println(thread.getName() + ": " + state);
    }
}
