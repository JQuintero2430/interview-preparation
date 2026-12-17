package dev.interview.concurrency.m11.s02;

// Child-JVM main: an exception that escapes run() ends only that thread; with no handler installed, the root
// ThreadGroup prints it on System.err, and main carries on.
public final class UncaughtProbe {

    private UncaughtProbe() {}

    public static void main(String[] args) throws InterruptedException {
        Thread importer = Thread.ofPlatform().name("importer").start(() -> {
            throw new IllegalStateException("bad row 42");
        });
        importer.join();
        System.out.println("importer alive=" + importer.isAlive());
        System.out.println("main still running");
    }
}
