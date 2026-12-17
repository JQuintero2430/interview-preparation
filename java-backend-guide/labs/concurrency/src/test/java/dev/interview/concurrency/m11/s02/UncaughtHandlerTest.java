package dev.interview.concurrency.m11.s02;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UncaughtHandlerTest {

    @Test
    @DisplayName("M11 §2 · a default uncaught-exception handler receives the thread and the exception")
    void defaultHandlerReceivesThreadAndException() throws InterruptedException {
        AtomicReference<String> reported = new AtomicReference<>();
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(
                (thread, error) -> reported.set(thread.getName() + ": " + error.getMessage()));
        try {
            Thread failing = Thread.ofPlatform().name("nightly-sync").start(() -> {
                throw new IllegalStateException("token expired");
            });
            failing.join(Duration.ofSeconds(5));
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous);
        }

        assertThat(reported.get()).isEqualTo("nightly-sync: token expired");
    }

    @Test
    @DisplayName("M11 §2 · a thread's own handler takes precedence over the default handler")
    void threadHandlerWins() throws InterruptedException {
        AtomicReference<String> reported = new AtomicReference<>("none");
        AtomicReference<String> byDefault = new AtomicReference<>("none");
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> byDefault.set(error.getMessage()));
        try {
            Thread failing = Thread.ofPlatform()
                    .name("ledger-close")
                    .uncaughtExceptionHandler((thread, error) -> reported.set(error.getMessage()))
                    .start(() -> {
                        throw new IllegalStateException("period locked");
                    });
            failing.join(Duration.ofSeconds(5));
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous);
        }

        assertThat(reported.get()).isEqualTo("period locked");
        assertThat(byDefault.get()).isEqualTo("none");
    }
}
