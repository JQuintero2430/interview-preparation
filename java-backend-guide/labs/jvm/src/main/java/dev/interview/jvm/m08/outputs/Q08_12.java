package dev.interview.jvm.m08.outputs;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

// Q08.12: the holder idiom. Settings is initialized when its static method name() is called; the instance is created
// only when instance() first touches Holder, and once, however many threads race for it. Run in a fresh JVM.
public final class Q08_12 {

    private static final int THREADS = 32;

    static final class Settings {
        static final AtomicInteger CONSTRUCTED = new AtomicInteger();

        static {
            System.out.println("Settings initialized");
        }

        private Settings() {
            CONSTRUCTED.incrementAndGet();
            System.out.println("Settings instance created");
        }

        static String name() {
            return "settings";
        }

        static Settings instance() {
            return Holder.INSTANCE; // getstatic Holder.INSTANCE: initializes Holder on first use
        }

        private static final class Holder {
            static final Settings INSTANCE = new Settings();
        }
    }

    private Q08_12() {}

    public static void main(String[] args) throws InterruptedException {
        System.out.println("name: " + Settings.name());
        List<Settings> seen = new CopyOnWriteArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = new java.util.ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            threads.add(Thread.ofPlatform().start(() -> {
                awaitQuietly(start);
                seen.add(Settings.instance());
            }));
        }
        start.countDown(); // all threads race for the first Settings.instance()
        for (Thread thread : threads) {
            thread.join();
        }
        System.out.println("threads: " + seen.size());
        System.out.println("distinct instances: " + seen.stream().distinct().count());
        System.out.println("constructor calls: " + Settings.CONSTRUCTED.get());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
