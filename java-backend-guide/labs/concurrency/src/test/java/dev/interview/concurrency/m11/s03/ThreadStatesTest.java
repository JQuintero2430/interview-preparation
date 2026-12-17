package dev.interview.concurrency.m11.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThreadStatesTest {

    private final List<Thread> started = new ArrayList<>();

    @AfterEach
    void endThreads() throws InterruptedException {
        for (Thread thread : started) {
            thread.interrupt();
            thread.join(Duration.ofSeconds(5));
        }
    }

    @Test
    @DisplayName("M11 §3 · a thread is NEW before start() and TERMINATED after join()")
    void newThenTerminated() throws InterruptedException {
        Thread worker = Thread.ofPlatform().name("short-job").unstarted(() -> {});
        assertThat(worker.getState()).isEqualTo(Thread.State.NEW);

        worker.start();
        worker.join();

        assertThat(worker.getState()).isEqualTo(Thread.State.TERMINATED);
        assertThat(worker.isAlive()).isFalse();
    }

    @Test
    @DisplayName("M11 §3 · a spinning thread is RUNNABLE")
    void spinningIsRunnable() throws InterruptedException {
        AtomicBoolean stop = new AtomicBoolean();
        Thread spinner = start(StateScenes.spinner("spinner", stop));
        try {
            assertThat(spinner.getState()).isEqualTo(Thread.State.RUNNABLE);
        } finally {
            stop.set(true);
            spinner.join(Duration.ofSeconds(5));
        }
    }

    @Test
    @DisplayName("M11 §3 · a thread in sleep is TIMED_WAITING")
    void sleepingIsTimedWaiting() {
        Thread sleeper = start(StateScenes.sleeper("sleeper"));

        ThreadStates.awaitState(sleeper, Thread.State.TIMED_WAITING);
        assertThat(sleeper.getState()).isEqualTo(Thread.State.TIMED_WAITING);
    }

    @Test
    @DisplayName("M11 §3 · a thread in wait() is WAITING and does not hold the monitor")
    void waitIsWaiting() {
        Object lock = new Object();
        Thread waiter = start(StateScenes.waiter("waiter", lock));

        ThreadStates.awaitState(waiter, Thread.State.WAITING);
        synchronized (lock) { // the waiter released the monitor, so this thread can enter
            assertThat(waiter.getState()).isEqualTo(Thread.State.WAITING);
        }
    }

    @Test
    @DisplayName("M11 §3 · join() is WAITING, join(millis) is TIMED_WAITING")
    void joinStates() {
        Thread target = start(StateScenes.sleeper("target"));
        Thread untimed = start(StateScenes.joiner("joiner", target));
        Thread timed =
                start(Thread.ofPlatform().name("timed-joiner").daemon(true).unstarted(() -> {
                    try {
                        target.join(Duration.ofHours(1).toMillis());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));

        ThreadStates.awaitState(untimed, Thread.State.WAITING);
        ThreadStates.awaitState(timed, Thread.State.TIMED_WAITING);
        assertThat(untimed.getState()).isEqualTo(Thread.State.WAITING);
        assertThat(timed.getState()).isEqualTo(Thread.State.TIMED_WAITING);
    }

    @Test
    @DisplayName("M11 §3 · LockSupport.park is WAITING, parkNanos is TIMED_WAITING")
    void parkStates() {
        Thread parked = start(Thread.ofPlatform().name("parked").daemon(true).unstarted(LockSupport::park));
        Thread timed = start(Thread.ofPlatform()
                .name("timed-parked")
                .daemon(true)
                .unstarted(() -> LockSupport.parkNanos(Duration.ofHours(1).toNanos())));

        ThreadStates.awaitState(parked, Thread.State.WAITING);
        ThreadStates.awaitState(timed, Thread.State.TIMED_WAITING);
        assertThat(parked.getState()).isEqualTo(Thread.State.WAITING);
        assertThat(timed.getState()).isEqualTo(Thread.State.TIMED_WAITING);
    }

    @Test
    @DisplayName("M11 §3 · a thread that cannot enter a held monitor is BLOCKED")
    void contenderIsBlocked() throws InterruptedException {
        Object lock = new Object();
        Thread contender;
        synchronized (lock) {
            contender = start(StateScenes.contender("contender", lock));
            ThreadStates.awaitState(contender, Thread.State.BLOCKED);
            assertThat(contender.getState()).isEqualTo(Thread.State.BLOCKED);
        }
        contender.join(Duration.ofSeconds(5)); // monitor released: the contender enters and ends
        assertThat(contender.getState()).isEqualTo(Thread.State.TERMINATED);
    }

    @Test
    @DisplayName("M11 §3 · a thread blocked in ServerSocket.accept() is RUNNABLE and uses no CPU")
    void acceptIsRunnable() throws IOException, InterruptedException {
        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread acceptor = start(StateScenes.acceptor("acceptor", server));

            ThreadStates.awaitInNative(acceptor);
            assertThat(acceptor.getState()).isEqualTo(Thread.State.RUNNABLE);
            assertNoCpuUsedOver(acceptor, Duration.ofMillis(300));
            assertThat(acceptor.getState()).isEqualTo(Thread.State.RUNNABLE);
        }
    }

    @Test
    @DisplayName("M11 §3 · a thread blocked in a socket read is RUNNABLE")
    void socketReadIsRunnable() throws IOException {
        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
                Socket client = new Socket(server.getInetAddress(), server.getLocalPort());
                Socket serverSide = server.accept()) {
            Thread reader = start(StateScenes.reader("reader", serverSide));

            ThreadStates.awaitInNative(reader);
            assertThat(reader.getState()).isEqualTo(Thread.State.RUNNABLE);
            assertThat(client.isConnected()).isTrue(); // the client sends nothing: the reader waits for bytes
        }
    }

    @Test
    @DisplayName("M11 §3 · getState() is a snapshot: it can be stale by the time the caller reads it")
    void stateIsASnapshot() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        Thread worker = start(Thread.ofPlatform().name("worker").daemon(true).unstarted(() -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        ThreadStates.awaitState(worker, Thread.State.WAITING);

        Thread.State seen = worker.getState();
        release.countDown();
        worker.join(Duration.ofSeconds(5));

        assertThat(seen).isEqualTo(Thread.State.WAITING);
        assertThat(worker.getState()).isEqualTo(Thread.State.TERMINATED); // the value read above is now wrong
    }

    private Thread start(Thread thread) {
        started.add(thread);
        thread.start();
        return thread;
    }

    private static void assertNoCpuUsedOver(Thread thread, Duration window) throws InterruptedException {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        assumeTrue(threads.isThreadCpuTimeSupported() && threads.isThreadCpuTimeEnabled());
        long before = threads.getThreadCpuTime(thread.threadId());
        Thread.sleep(window); // the measurement window, not a way to order threads
        long used = threads.getThreadCpuTime(thread.threadId()) - before;
        assertThat(Duration.ofNanos(used)).isLessThan(window.dividedBy(3));
    }
}
