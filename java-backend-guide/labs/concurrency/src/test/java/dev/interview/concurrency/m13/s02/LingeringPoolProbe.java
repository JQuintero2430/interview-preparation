package dev.interview.concurrency.m13.s02;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

// Child-JVM main for LingeringPoolTest (M13 §2). Mode "forgotten": a fixed pool with the default (non-daemon) thread
// factory runs one task and main returns without shutting it down; a daemon thread waits for a line on stdin and only
// then calls shutdown(). Mode "daemon-pool": the pool's threads are daemons and a second task is still waiting when
// main returns, so the JVM exits and that task never finishes.
public final class LingeringPoolProbe {

    public static void main(String[] args) throws Exception {
        if (args[0].equals("forgotten")) {
            forgotten();
        } else {
            daemonPool();
        }
        System.out.println("main returned");
    }

    private static void forgotten() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<String> done =
                pool.submit(() -> "task done on " + Thread.currentThread().getName());
        System.out.println(done.get(10, TimeUnit.SECONDS));
        Thread stdinWatcher = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                in.readLine();
                System.out.println("shutdown requested");
                pool.shutdown();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        stdinWatcher.setDaemon(true); // this thread alone does not keep the JVM alive
        stdinWatcher.start();
    }

    private static void daemonPool() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(
                2, Thread.ofPlatform().name("daemon-", 1).daemon().factory());
        CountDownLatch never = new CountDownLatch(1);
        System.out.println(pool.submit(() -> "task done").get(10, TimeUnit.SECONDS));
        pool.execute(() -> {
            try {
                never.await(30, TimeUnit.SECONDS);
                System.out.println("second task finished");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }
}
