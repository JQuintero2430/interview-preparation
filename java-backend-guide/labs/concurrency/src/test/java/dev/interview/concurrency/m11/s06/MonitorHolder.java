package dev.interview.concurrency.m11.s06;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Test helper for M11 §6: a daemon thread that enters an object's monitor with a synchronized statement and keeps it
// until close(). hold() returns only once the monitor is held, so the next line of the test runs while it is.
final class MonitorHolder implements AutoCloseable {

    private static final Duration BOUND = Duration.ofSeconds(5);

    private final CountDownLatch held = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final Thread thread;

    private MonitorHolder(Object monitor) {
        thread = Thread.ofPlatform().name("m11-s06-holder").daemon(true).unstarted(() -> {
            synchronized (monitor) {
                held.countDown();
                awaitQuietly(release);
            }
        });
    }

    static MonitorHolder hold(Object monitor) throws InterruptedException {
        MonitorHolder holder = new MonitorHolder(monitor);
        holder.thread.start();
        assertThat(holder.held.await(BOUND.toMillis(), TimeUnit.MILLISECONDS))
                .as("holder entered the monitor")
                .isTrue();
        return holder;
    }

    @Override
    public void close() throws InterruptedException {
        release.countDown();
        assertThat(thread.join(BOUND)).as("holder ended").isTrue();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
