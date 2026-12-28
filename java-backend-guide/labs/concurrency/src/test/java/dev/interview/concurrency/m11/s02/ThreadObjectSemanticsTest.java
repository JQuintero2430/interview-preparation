package dev.interview.concurrency.m11.s02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThreadObjectSemanticsTest {

    // A Thread subclass is also a Runnable, so anything that runs a Runnable can call its run() on another thread.
    static final class ReportThread extends Thread {
        final AtomicReference<Thread> ranOn = new AtomicReference<>();

        ReportThread() {
            super("report-thread");
        }

        @Override
        public void run() {
            ranOn.set(Thread.currentThread());
        }
    }

    @Test
    @DisplayName("M11 §2 · a Thread subclass submitted to a pool runs on the pool thread while its own Thread object"
            + " stays NEW")
    void threadSubclassRunsOnAPool() throws Exception {
        ReportThread task = new ReportThread();
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            pool.submit(task).get(5, TimeUnit.SECONDS);
        }

        assertThat(task.ranOn.get().getName()).startsWith("pool-").isNotEqualTo("report-thread");
        assertThat(task.getState()).isEqualTo(Thread.State.NEW);
        assertThat(task.isAlive()).isFalse();
    }

    @Test
    @DisplayName("M11 §2 · a Thread subclass handed to a virtual thread runs on that virtual thread")
    void threadSubclassRunsOnAVirtualThread() throws InterruptedException {
        ReportThread task = new ReportThread();

        Thread carrierOfTheTask = Thread.ofVirtual().start(task);
        carrierOfTheTask.join(Duration.ofSeconds(5));

        assertThat(task.ranOn.get()).isSameAs(carrierOfTheTask);
        assertThat(task.ranOn.get().isVirtual()).isTrue();
        assertThat(task.getState()).isEqualTo(Thread.State.NEW);
    }

    @Test
    @DisplayName("M11 §2 · setDaemon throws only on a live thread: before start and after termination it does not")
    void setDaemonThrowsOnlyWhileAlive() throws InterruptedException {
        Thread finished = new Thread(() -> {});
        finished.setDaemon(true);
        finished.start();
        finished.join(Duration.ofSeconds(5).toMillis()); // join(long) waits for isAlive() to be false (HOUSE-39)
        assertThat(finished.isAlive()).isFalse();

        finished.setDaemon(false);

        assertThat(finished.isDaemon()).isFalse();
    }

    @Test
    @DisplayName("M11 §2 · a Runnable given to submit delivers its failure through Future.get as ExecutionException")
    void submittedRunnableFailureReachesGet() {
        IllegalStateException failure = new IllegalStateException("ledger locked");
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> result = pool.submit((Runnable) () -> {
                throw failure;
            });

            assertThatThrownBy(() -> result.get(5, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCause(failure);
        }
    }
}
