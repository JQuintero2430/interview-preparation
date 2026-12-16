package dev.interview.concurrency.m11.smoke;

import java.util.concurrent.CountDownLatch;

// Child-JVM main for the smoke test: a daemon thread that never ends must not keep the JVM alive.
public final class DaemonProbe {

    private DaemonProbe() {}

    public static void main(String[] args) throws InterruptedException {
        CountDownLatch running = new CountDownLatch(1);
        Thread daemon = Thread.ofPlatform().name("forever").daemon(true).start(() -> {
            running.countDown();
            while (true) {
                Thread.onSpinWait();
            }
        });
        running.await();
        System.out.println(daemon.getName() + " daemon=" + daemon.isDaemon() + " alive=" + daemon.isAlive());
        System.out.println("main returns");
    }
}
