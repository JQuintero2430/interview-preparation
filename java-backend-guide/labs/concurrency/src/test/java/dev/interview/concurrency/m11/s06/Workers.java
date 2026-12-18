package dev.interview.concurrency.m11.s06;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

// Test helper for M11 §6: starts an action on a named daemon thread, and checks with a bound that it finished.
final class Workers {

    static final Duration BOUND = Duration.ofSeconds(5);

    private Workers() {}

    static Thread start(String name, Runnable action) {
        return Thread.ofPlatform().name(name).daemon(true).start(action);
    }

    static void assertFinishes(Thread worker) throws InterruptedException {
        assertThat(worker.join(BOUND)).as("%s finished", worker.getName()).isTrue();
    }

    static void runAndAssertFinishes(String name, Runnable action) throws InterruptedException {
        assertFinishes(start(name, action));
    }
}
