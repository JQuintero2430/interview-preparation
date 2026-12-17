package dev.interview.concurrency.m11.s03;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

// Unstarted daemon threads, each built to sit in one Thread.State once started (M11 §3). Every scene ends when the
// thread is interrupted, when its socket is closed, or when the thing it waits for happens.
public final class StateScenes {

    private StateScenes() {}

    // RUNNABLE: busy on a CPU (or ready to be), checking a flag in a loop.
    public static Thread spinner(String name, AtomicBoolean stop) {
        return daemon(name, () -> {
            while (!stop.get()) {
                Thread.onSpinWait();
            }
        });
    }

    // TIMED_WAITING: inside Thread.sleep.
    public static Thread sleeper(String name) {
        return daemon(name, () -> {
            try {
                Thread.sleep(Duration.ofHours(1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    // WAITING: inside lock.wait(), which released the monitor of lock.
    public static Thread waiter(String name, Object lock) {
        return daemon(name, () -> {
            synchronized (lock) {
                try {
                    while (true) {
                        lock.wait();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
    }

    // BLOCKED: trying to enter a synchronized block whose monitor another thread holds.
    public static Thread contender(String name, Object lock) {
        return daemon(name, () -> {
            synchronized (lock) {
                // entered: the scene is over as soon as the monitor is free
            }
        });
    }

    // WAITING: inside target.join(), until target terminates.
    public static Thread joiner(String name, Thread target) {
        return daemon(name, () -> {
            try {
                target.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    // RUNNABLE, although it uses no CPU: blocked in the operating system, waiting for a connection.
    public static Thread acceptor(String name, ServerSocket server) {
        return daemon(name, () -> {
            try (Socket accepted = server.accept()) {
                accepted.getInputStream().close();
            } catch (IOException e) {
                // the server socket was closed: the scene is over
            }
        });
    }

    // RUNNABLE, although it uses no CPU: blocked in the operating system, waiting for bytes.
    public static Thread reader(String name, Socket socket) {
        return daemon(name, () -> {
            try {
                socket.getInputStream().read();
            } catch (IOException e) {
                // the socket was closed: the scene is over
            }
        });
    }

    private static Thread daemon(String name, Runnable scene) {
        return Thread.ofPlatform().name(name).daemon(true).unstarted(scene);
    }
}
