package dev.interview.concurrency.m11.s02;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;

// Child-JVM main: a daemon thread blocked forever does not keep the JVM alive once main returns.
public final class DaemonOnlyProbe {

    private DaemonOnlyProbe() {}

    public static void main(String[] args) throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        ThreadFactory daemons = NamedThreads.daemonFactory("heartbeat-");
        Thread heartbeat = daemons.newThread(() -> {
            started.countDown();
            try {
                never.await(); // nobody counts this down
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            System.out.println("never printed");
        });
        heartbeat.start();
        started.await();
        System.out.println(heartbeat.getName() + " daemon=" + heartbeat.isDaemon() + " alive=" + heartbeat.isAlive());
        System.out.println("main returns");
    }
}
