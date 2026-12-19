package dev.interview.concurrency.m11.outputs;

import java.util.concurrent.CountDownLatch;

// Q11.05: who keeps the JVM alive. main is a started user thread; a new thread inherits its creator's daemon
// status; setDaemon works only before start(); the JVM exits when the last user thread ends.
public final class Q11_05 {

    private Q11_05() {}

    public static void main(String[] args) {
        Thread mainThread = Thread.currentThread();
        System.out.println("main is daemon: " + mainThread.isDaemon());
        try {
            mainThread.setDaemon(true);
        } catch (IllegalThreadStateException e) {
            System.out.println("main.setDaemon(true): " + e.getClass().getSimpleName());
        }

        Thread heartbeat = new Thread(Q11_05::beatForever, "heartbeat");
        System.out.println("heartbeat inherits daemon: " + heartbeat.isDaemon());
        heartbeat.setDaemon(true); // allowed: not started yet
        heartbeat.start();

        Thread report = new Thread(() -> writeReportAfter(mainThread), "report");
        report.start(); // a user thread, like its creator

        System.out.println("main returns");
    }

    private static void beatForever() {
        try {
            new CountDownLatch(1).await(); // nobody counts down: waits until the JVM ends
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            System.out.println("heartbeat finally");
        }
    }

    private static void writeReportAfter(Thread mainThread) {
        try {
            mainThread.join(); // returns once main has returned
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        System.out.println("report written, main alive: " + mainThread.isAlive());
    }
}
