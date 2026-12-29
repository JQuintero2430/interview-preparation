package dev.interview.concurrency.m13.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TimerTest {

    @Test
    @DisplayName("M13 §6 · one Timer thread runs every task of the timer, one after the other")
    void oneThreadForEveryTask() throws Exception {
        Timer timer = new Timer("s06-timer", true);
        List<String> threads = new CopyOnWriteArrayList<>();
        CountDownLatch bothRan = new CountDownLatch(2);
        try {
            timer.schedule(task(() -> record(threads, bothRan)), 0);
            timer.schedule(task(() -> record(threads, bothRan)), 0);

            assertThat(bothRan.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(threads).containsExactly("s06-timer", "s06-timer");
        } finally {
            timer.cancel();
        }
    }

    @Test
    @DisplayName(
            "M13 §6 · Timer's thread dies with the first uncaught exception and later schedules throw IllegalStateException")
    void anExceptionKillsTheTimer() throws Exception {
        Timer timer = new Timer("s06-timer-dies", true);
        CompletableFuture<Thread> timerThread = new CompletableFuture<>();
        TimerTask later = task(() -> {});
        timer.schedule(later, Duration.ofHours(1).toMillis()); // queued before the failure
        timer.schedule(
                task(() -> {
                    timerThread.complete(Thread.currentThread());
                    throw new IllegalStateException("report job failed");
                }),
                0);

        Thread thread = timerThread.get(10, TimeUnit.SECONDS);
        assertThat(thread.join(Duration.ofSeconds(10))).isTrue(); // the only thread of the timer has ended

        assertThatThrownBy(() -> timer.schedule(task(() -> {}), 0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Timer already cancelled.");
        assertThat(later.cancel()).isTrue(); // still "scheduled": it never ran, and now it never will
    }

    @Test
    @DisplayName("M13 §6 · a ScheduledThreadPoolExecutor keeps its thread and its other tasks when one task throws")
    void aScheduledPoolSurvivesAFailingTask() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(
                1, Thread.ofPlatform().name("s06-survivor-", 1).daemon().factory());
        try {
            ScheduledFuture<String> failing = scheduler.schedule(
                    () -> {
                        throw new IllegalStateException("report job failed");
                    },
                    0,
                    TimeUnit.MILLISECONDS);
            ScheduledFuture<String> next =
                    scheduler.schedule(() -> Thread.currentThread().getName(), 10, TimeUnit.MILLISECONDS);

            assertThat(next.get(10, TimeUnit.SECONDS)).isEqualTo("s06-survivor-1");
            assertThat(failing.state()).isEqualTo(Future.State.FAILED);
            assertThat(scheduler.getPoolSize()).isEqualTo(1);
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }

    private static void record(List<String> threads, CountDownLatch ran) {
        threads.add(Thread.currentThread().getName());
        ran.countDown();
    }

    private static TimerTask task(Runnable body) {
        return new TimerTask() {
            @Override
            public void run() {
                body.run();
            }
        };
    }
}
