package dev.interview.concurrency.m11.s04;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.Pipe;
import java.nio.channels.Selector;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// What Thread.interrupt() does to a thread blocked in each kind of call (M11 §4). Each test waits until the thread
// is in the call (ThreadStates), interrupts it, and checks how the call ended and what the interrupt status is.
class BlockingCallsTest {

    private static final Duration BOUND = Duration.ofSeconds(2);

    // What the blocked thread saw when its call ended: the exception (or null) and its own interrupt status.
    private record Ending(Throwable thrown, boolean statusAfter) {}

    @FunctionalInterface
    private interface BlockingCall {
        void run() throws Exception;
    }

    @Test
    @DisplayName("M11 §4 · interrupting a sleeping thread throws InterruptedException and clears the status")
    void sleepThrowsAndClears() throws Exception {
        Ending ending = interruptWhileBlocked(() -> Thread.sleep(Duration.ofHours(1)), Thread.State.TIMED_WAITING);

        assertThat(ending.thrown()).isInstanceOf(InterruptedException.class);
        assertThat(ending.statusAfter()).isFalse();
    }

    @Test
    @DisplayName("M11 §4 · interrupting a thread in join() throws InterruptedException and clears the status")
    void joinThrowsAndClears() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        Thread endless = Thread.ofPlatform().name("endless").daemon(true).start(() -> {
            try {
                never.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            Ending ending = interruptWhileBlocked(endless::join, Thread.State.WAITING);

            assertThat(ending.thrown()).isInstanceOf(InterruptedException.class);
            assertThat(ending.statusAfter()).isFalse();
            assertThat(endless.isAlive()).isTrue(); // the joiner gave up; the joined thread is untouched
        } finally {
            never.countDown();
            endless.join(Duration.ofSeconds(5));
        }
    }

    @Test
    @DisplayName("M11 §4 · interrupting a thread in wait() throws only after it re-acquires the monitor")
    void waitThrowsAfterReacquiringTheMonitor() throws InterruptedException {
        Object lock = new Object();
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicBoolean heldInCatch = new AtomicBoolean();
        AtomicBoolean statusInCatch = new AtomicBoolean(true);
        Thread waiter = Thread.ofPlatform().name("waiter").daemon(true).start(() -> {
            synchronized (lock) {
                try {
                    while (true) {
                        lock.wait();
                    }
                } catch (InterruptedException e) {
                    heldInCatch.set(Thread.holdsLock(lock));
                    statusInCatch.set(Thread.currentThread().isInterrupted());
                    thrown.set(e);
                }
            }
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING);

        synchronized (lock) {
            waiter.interrupt();
            // removed from the wait set, but it must re-lock the monitor this thread holds before it can throw
            ThreadStates.awaitState(waiter, Thread.State.BLOCKED);
            assertThat(thrown.get()).isNull();
        }
        assertThat(waiter.join(BOUND)).isTrue();

        assertThat(thrown.get()).isInstanceOf(InterruptedException.class);
        assertThat(heldInCatch).isTrue();
        assertThat(statusInCatch).isFalse();
    }

    @Test
    @DisplayName("M11 §4 · an interrupt does not free a thread BLOCKED on a monitor; it enters with the status set")
    void blockedOnMonitorIgnoresInterrupt() throws InterruptedException {
        Object lock = new Object();
        AtomicBoolean statusOnEntry = new AtomicBoolean();
        Thread contender = Thread.ofPlatform().name("contender").daemon(true).unstarted(() -> {
            synchronized (lock) {
                statusOnEntry.set(Thread.currentThread().isInterrupted());
            }
        });
        synchronized (lock) {
            contender.start();
            ThreadStates.awaitState(contender, Thread.State.BLOCKED);
            contender.interrupt();

            assertThat(contender.join(Duration.ofMillis(300))).isFalse();
            assertThat(contender.getState()).isEqualTo(Thread.State.BLOCKED);
        }
        assertThat(contender.join(BOUND)).isTrue();

        assertThat(statusOnEntry).isTrue();
    }

    @Test
    @DisplayName("M11 §4 · interrupting a thread in BlockingQueue.take() throws InterruptedException")
    void takeThrows() throws Exception {
        BlockingQueue<String> queue = new LinkedBlockingQueue<>();

        Ending ending = interruptWhileBlocked(queue::take, Thread.State.WAITING);

        assertThat(ending.thrown()).isInstanceOf(InterruptedException.class);
        assertThat(ending.statusAfter()).isFalse();
    }

    @Test
    @DisplayName("M11 §4 · LockSupport.park() returns on interrupt, with no exception and the status still set")
    void parkReturnsWithStatusSet() throws Exception {
        Ending ending = interruptWhileBlocked(LockSupport::park, Thread.State.WAITING);

        assertThat(ending.thrown()).isNull();
        assertThat(ending.statusAfter()).isTrue();
    }

    @Test
    @DisplayName("M11 §4 · an interrupt closes an InterruptibleChannel and throws ClosedByInterruptException")
    void interruptibleChannelIsClosed() throws Exception {
        try (Pipe.SourceChannel source = Pipe.open().source()) {
            Ending ending = interruptWhileInNative(() -> source.read(ByteBuffer.allocate(16)));

            assertThat(ending.thrown()).isInstanceOf(ClosedByInterruptException.class);
            assertThat(ending.statusAfter()).isTrue();
            assertThat(source.isOpen()).isFalse();
        }
    }

    @Test
    @DisplayName("M11 §4 · with the status already set, a channel read closes the channel and throws at once")
    void interruptedBeforeChannelRead() throws Exception {
        Pipe.SourceChannel source = Pipe.open().source();
        AtomicReference<Ending> ending = new AtomicReference<>();
        Thread thread = Thread.ofPlatform().daemon(true).start(() -> {
            Thread.currentThread().interrupt();
            ending.set(endingOf(() -> source.read(ByteBuffer.allocate(16))));
        });

        assertThat(thread.join(BOUND)).isTrue();
        assertThat(ending.get().thrown()).isInstanceOf(ClosedByInterruptException.class);
        assertThat(ending.get().statusAfter()).isTrue();
        assertThat(source.isOpen()).isFalse();
    }

    @Test
    @DisplayName("M11 §4 · an interrupt makes Selector.select() return, with the status set and the selector open")
    void selectorReturns() throws Exception {
        try (Selector selector = Selector.open()) {
            Ending ending = interruptWhileInNative(selector::select);

            assertThat(ending.thrown()).isNull();
            assertThat(ending.statusAfter()).isTrue();
            assertThat(selector.isOpen()).isTrue();
        }
    }

    @Test
    @DisplayName(
            "M11 §4 · a platform thread blocked in a classic socket read ignores interrupt until the socket is closed")
    void classicSocketReadIgnoresInterrupt() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                Socket client = new Socket(server.getInetAddress(), server.getLocalPort());
                Socket accepted = server.accept()) {
            InputStream in = client.getInputStream();
            AtomicReference<Ending> ending = new AtomicReference<>();
            Thread reader =
                    Thread.ofPlatform().name("socket-reader").daemon(true).start(() -> ending.set(endingOf(in::read)));
            try {
                ThreadStates.awaitInNative(reader);
                reader.interrupt();

                assertThat(reader.join(Duration.ofMillis(300))).isFalse(); // still blocked after the interrupt
                assertThat(reader.isInterrupted()).isTrue(); // the status is set; nothing reads it
                client.close();
                assertThat(reader.join(BOUND)).isTrue(); // closing the socket unblocks the read
            } finally {
                client.close();
                reader.join(Duration.ofSeconds(5));
            }
            assertThat(ending.get().thrown()).isInstanceOf(IOException.class);
            assertThat(ending.get().statusAfter()).isTrue();
            assertThat(accepted.isClosed()).isFalse();
        }
    }

    private static Ending interruptWhileBlocked(BlockingCall call, Thread.State blockedState)
            throws InterruptedException {
        AtomicReference<Ending> ending = new AtomicReference<>();
        Thread thread = Thread.ofPlatform().name("blocked").daemon(true).start(() -> ending.set(endingOf(call)));
        ThreadStates.awaitState(thread, blockedState);
        thread.interrupt();
        assertThat(thread.join(BOUND))
                .as("the call ended within %s of the interrupt", BOUND)
                .isTrue();
        return ending.get();
    }

    private static Ending interruptWhileInNative(BlockingCall call) throws InterruptedException {
        AtomicReference<Ending> ending = new AtomicReference<>();
        Thread thread = Thread.ofPlatform().name("blocked").daemon(true).start(() -> ending.set(endingOf(call)));
        ThreadStates.awaitInNative(thread);
        thread.interrupt();
        assertThat(thread.join(BOUND))
                .as("the call ended within %s of the interrupt", BOUND)
                .isTrue();
        return ending.get();
    }

    private static Ending endingOf(BlockingCall call) {
        Throwable thrown = null;
        try {
            call.run();
        } catch (Exception e) {
            thrown = e;
        }
        return new Ending(thrown, Thread.currentThread().isInterrupted());
    }
}
