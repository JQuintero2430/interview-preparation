package dev.interview.concurrency.m11.s02;

// Child-JVM main: a user (non-daemon) thread waits until main has returned, then does its work. The JVM is
// still running when it prints, because the shutdown sequence waits for every started non-daemon thread.
public final class UserThreadProbe {

    private UserThreadProbe() {}

    public static void main(String[] args) {
        Thread mainThread = Thread.currentThread();
        NamedThreads.startUserThread("exporter", () -> {
            try {
                mainThread.join(); // returns once main has returned
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            System.out.println("exporter: main alive=" + mainThread.isAlive());
            System.out.println("exporter ends");
        });
        System.out.println("main returns");
    }
}
