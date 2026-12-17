package dev.interview.concurrency.m11.s02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DaemonAndPriorityTest {

    @Test
    @DisplayName("M11 §2 · setDaemon after start throws IllegalThreadStateException")
    void setDaemonOnLiveThreadThrows() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        Thread worker = Thread.ofPlatform().daemon(true).start(() -> awaitQuietly(release));
        try {
            assertThatThrownBy(() -> worker.setDaemon(false)).isInstanceOf(IllegalThreadStateException.class);
        } finally {
            release.countDown();
            worker.join(Duration.ofSeconds(5));
        }
    }

    @Test
    @DisplayName("M11 §2 · daemon status and priority are inherited from the creating thread")
    void daemonAndPriorityInherited() throws InterruptedException {
        List<String> seen = new ArrayList<>();
        Thread parent = Thread.ofPlatform().daemon(true).priority(7).unstarted(() -> {
            Thread viaConstructor = new Thread(() -> {});
            Thread viaBuilder = Thread.ofPlatform().unstarted(() -> {});
            Thread overridden = Thread.ofPlatform()
                    .daemon(false)
                    .priority(Thread.NORM_PRIORITY)
                    .unstarted(() -> {});
            for (Thread child : List.of(viaConstructor, viaBuilder, overridden)) {
                seen.add(child.isDaemon() + "/" + child.getPriority());
            }
        });

        parent.start();
        parent.join(Duration.ofSeconds(5));

        assertThat(seen).containsExactly("true/7", "true/7", "false/5");
    }

    @Test
    @DisplayName("M11 §2 · a builder factory names threads prefix0, prefix1 and makes them daemons")
    void builderFactory() {
        ThreadFactory factory = NamedThreads.daemonFactory("audit-");

        Thread first = factory.newThread(() -> {});
        Thread second = factory.newThread(() -> {});

        assertThat(List.of(first.getName(), second.getName())).containsExactly("audit-0", "audit-1");
        assertThat(first.isDaemon()).isTrue();
        assertThat(first.getState()).isEqualTo(Thread.State.NEW);
    }

    @Test
    @DisplayName("M11 §2 · a virtual thread is always a daemon with NORM_PRIORITY")
    void virtualThreadIsDaemon() {
        Thread virtual = Thread.ofVirtual().unstarted(() -> {});

        assertThat(virtual.isDaemon()).isTrue();
        assertThat(virtual.getPriority()).isEqualTo(Thread.NORM_PRIORITY);
        assertThatThrownBy(() -> virtual.setDaemon(false)).isInstanceOf(IllegalArgumentException.class);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
