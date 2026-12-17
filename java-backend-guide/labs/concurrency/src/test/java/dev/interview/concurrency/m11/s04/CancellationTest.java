package dev.interview.concurrency.m11.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CancellationTest {

    private static final Duration BOUND = Duration.ofSeconds(2);

    @Test
    @DisplayName("M11 §4 · PrimeCounter counts the primes below a limit")
    void primeCounterCounts() throws InterruptedException {
        assertThat(PrimeCounter.countPrimesBelow(100)).isEqualTo(25);
        assertThat(PrimeCounter.countPrimesBelow(100_000)).isEqualTo(9_592);
    }

    @Test
    @DisplayName("M11 §4 · a busy loop that polls the status stops within 2 s of the interrupt")
    void pollingLoopStops() throws InterruptedException {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicBoolean statusAfter = new AtomicBoolean(true);
        Thread counter = Thread.ofPlatform().name("prime-counter").daemon(true).start(() -> {
            try {
                PrimeCounter.countPrimesBelow(Long.MAX_VALUE);
            } catch (InterruptedException e) {
                thrown.set(e);
                statusAfter.set(Thread.currentThread().isInterrupted());
            }
        });

        counter.interrupt();

        assertThat(counter.join(BOUND)).isTrue();
        assertThat(thrown.get())
                .isInstanceOf(InterruptedException.class)
                .hasMessageStartingWith("prime count cancelled");
        assertThat(statusAfter).isFalse(); // cleared by Thread.interrupted(), as the JDK's blocking methods do
    }

    @Test
    @DisplayName("M11 §4 · a busy loop that never polls the status keeps running after the interrupt")
    void nonPollingLoopKeepsRunning() throws InterruptedException {
        AtomicLong iterations = new AtomicLong();
        AtomicBoolean stop = new AtomicBoolean();
        Thread spinner = Thread.ofPlatform().name("spinner").daemon(true).start(() -> {
            while (!stop.get()) {
                iterations.incrementAndGet(); // never looks at the interrupt status
            }
        });
        try {
            spinner.interrupt();
            long atInterrupt = iterations.get();
            Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> iterations.get() > atInterrupt + 1_000_000);

            assertThat(spinner.isAlive()).isTrue();
            assertThat(spinner.isInterrupted()).isTrue(); // set, and ignored
        } finally {
            stop.set(true);
            spinner.join(Duration.ofSeconds(5));
        }
    }

    @Test
    @DisplayName("M11 §4 · Retry propagates InterruptedException from its pause instead of retrying")
    void retryPropagatesInterruption() throws InterruptedException {
        AtomicInteger attempts = new AtomicInteger();
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread caller = Thread.ofPlatform().name("retrying-caller").daemon(true).start(() -> {
            try {
                Retry.withPause(
                        () -> {
                            attempts.incrementAndGet();
                            throw new IOException("unavailable");
                        },
                        5,
                        Duration.ofHours(1));
            } catch (IOException | InterruptedException e) {
                thrown.set(e);
            }
        });
        ThreadStates.awaitState(caller, Thread.State.TIMED_WAITING); // in the pause after the first attempt

        caller.interrupt();

        assertThat(caller.join(BOUND)).isTrue();
        assertThat(thrown.get()).isInstanceOf(InterruptedException.class);
        assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("M11 §4 · Retry returns the first success and rethrows the last IOException after the last attempt")
    void retryOutcomes() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Retry.Attempt<String> secondSucceeds = () -> {
            if (calls.incrementAndGet() < 2) {
                throw new IOException("attempt " + calls.get());
            }
            return "ok";
        };
        AtomicInteger failures = new AtomicInteger();
        Retry.Attempt<String> alwaysFails = () -> {
            throw new IOException("attempt " + failures.incrementAndGet());
        };

        assertThat(Retry.withPause(secondSucceeds, 3, Duration.ZERO)).isEqualTo("ok");
        assertThatThrownBy(() -> Retry.withPause(alwaysFails, 3, Duration.ZERO))
                .isInstanceOf(IOException.class)
                .hasMessage("attempt 3");
        assertThatThrownBy(() -> Retry.withPause(alwaysFails, 0, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("M11 §4 · StockSyncTask ends within 2 s of an interrupt during its pause and leaves the status set")
    void stockSyncTaskRestoresTheStatus() throws InterruptedException {
        CountDownLatch firstAttempt = new CountDownLatch(1);
        AtomicBoolean failureReported = new AtomicBoolean();
        AtomicBoolean statusAfterRun = new AtomicBoolean();
        StockSyncTask task = new StockSyncTask(
                () -> {
                    firstAttempt.countDown();
                    throw new IOException("inventory service unavailable");
                },
                stock -> {},
                e -> failureReported.set(true));
        Thread worker = Thread.ofPlatform().name("stock-sync").daemon(true).start(() -> {
            task.run();
            statusAfterRun.set(Thread.currentThread().isInterrupted());
        });
        firstAttempt.await();
        ThreadStates.awaitState(worker, Thread.State.TIMED_WAITING);

        worker.interrupt();

        assertThat(worker.join(BOUND)).isTrue();
        assertThat(statusAfterRun).isTrue();
        assertThat(failureReported).isFalse();
    }

    @Test
    @DisplayName("M11 §4 · SocketLineReader delivers lines, ignores a bare interrupt, and cancel() ends it within 2 s")
    void socketLineReaderCancel() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                Socket client = new Socket(server.getInetAddress(), server.getLocalPort());
                Socket accepted = server.accept()) {
            List<String> lines = new CopyOnWriteArrayList<>();
            SocketLineReader reader = new SocketLineReader("line-reader", client, lines::add);
            Thread thread = reader.start();
            try {
                OutputStream out = accepted.getOutputStream();
                out.write("price 10\nprice 11\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> lines.size() == 2);
                ThreadStates.awaitInNative(thread);

                thread.interrupt();
                assertThat(thread.join(Duration.ofMillis(300))).isFalse(); // a bare interrupt does not unblock it

                reader.cancel();
                assertThat(thread.join(BOUND)).isTrue();
            } finally {
                reader.cancel();
                thread.join(Duration.ofSeconds(5));
            }
            assertThat(lines).containsExactly("price 10", "price 11");
            assertThat(client.isClosed()).isTrue();
        }
    }
}
