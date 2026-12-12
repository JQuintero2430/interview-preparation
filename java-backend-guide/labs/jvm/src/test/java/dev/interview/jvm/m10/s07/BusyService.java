package dev.interview.jvm.m10.s07;

import dev.interview.jvm.m10.support.RunningJvm;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

// Child main for the thread-state tests: a service whose threads are stuck in every way a dump distinguishes.
// - request-0 holds the only permit of a one-connection pool and reads from a socket that never answers;
// - request-1 .. request-5 wait for that permit (pool starvation);
// - cache-owner sleeps while holding the PriceCache monitor, and cache-reader-1 .. 3 wait to enter it;
// - notified-waiter was notified, but notifier still holds the monitor, so it cannot return from wait();
// - virtual-sleeper is a sleeping virtual thread.
// It prints the ready line once every thread is in its expected state, then waits to be killed.
public final class BusyService {

    static final String HOLDER = "request-0";
    static final int WAITERS = 5;
    static final String CACHE_OWNER = "cache-owner";
    static final int READERS = 3;
    static final String NOTIFIED = "notified-waiter";
    static final String NOTIFIER = "notifier";
    static final String VIRTUAL = "virtual-sleeper";

    static final class PriceCache {}

    private static final PriceCache CACHE = new PriceCache();
    private static final Object SIGNAL = new Object();
    private static boolean signalled; // guarded by SIGNAL

    private BusyService() {}

    public static void main(String[] args) throws IOException, InterruptedException {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        try (var server = new ServerSocket(0, 50, loopback);
                var client = new Socket(loopback, server.getLocalPort());
                var silentPeer = server.accept()) { // accepted and never written to
            starvePool(client.getInputStream());
            contendForCache();
            blockAfterNotify();
            ThreadStates.await(
                    Thread.ofVirtual().name(VIRTUAL).start(BusyService::sleepLong), Thread.State.TIMED_WAITING);
            System.out.println(RunningJvm.READY);
            TimeUnit.MINUTES.sleep(5);
        }
    }

    private static void starvePool(InputStream neverAnswers) {
        var pool = new Semaphore(1);
        Thread holder = start(HOLDER, () -> {
            pool.acquireUninterruptibly();
            readOneByte(neverAnswers);
        });
        ThreadStates.awaitFrame(holder, "java.net.Socket$SocketInputStream", "read");
        for (int i = 1; i <= WAITERS; i++) {
            ThreadStates.await(start("request-" + i, pool::acquireUninterruptibly), Thread.State.WAITING);
        }
    }

    private static void contendForCache() {
        Thread owner = start(CACHE_OWNER, () -> {
            synchronized (CACHE) {
                sleepLong();
            }
        });
        ThreadStates.await(owner, Thread.State.TIMED_WAITING);
        for (int i = 1; i <= READERS; i++) {
            ThreadStates.await(start("cache-reader-" + i, BusyService::readCache), Thread.State.BLOCKED);
        }
    }

    private static void blockAfterNotify() {
        Thread waiter = start(NOTIFIED, BusyService::waitForSignal);
        ThreadStates.await(waiter, Thread.State.WAITING);
        start(NOTIFIER, () -> {
            synchronized (SIGNAL) {
                signalled = true;
                SIGNAL.notifyAll();
                sleepLong(); // keeps the monitor, so the notified thread cannot re-enter it
            }
        });
        ThreadStates.await(waiter, Thread.State.BLOCKED);
    }

    private static void waitForSignal() {
        synchronized (SIGNAL) {
            while (!signalled) {
                try {
                    SIGNAL.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private static void readCache() {
        synchronized (CACHE) {
            CACHE.hashCode();
        }
    }

    private static void readOneByte(InputStream in) {
        try {
            in.read();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void sleepLong() {
        try {
            TimeUnit.MINUTES.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Thread start(String name, Runnable body) {
        return Thread.ofPlatform().name(name).daemon().start(body);
    }
}
