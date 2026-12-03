package dev.interview.jvm.m08.support;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Records which classes ran their static initializers (created by SEC-M08-04, read-only afterwards).
// Classes compiled in memory call record(...) from a static initializer; they are loaded by a fresh child loader,
// so this class, loaded once by the application loader, is the one log they all share. Tests call reset() first.
public final class InitLog {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final List<String> EVENTS = new ArrayList<>();
    private static CountDownLatch gate = new CountDownLatch(1);

    private InitLog() {}

    // Returns an int so an interface field can call it: `int ID = InitLog.record("Plain");`.
    public static synchronized int record(String event) {
        EVENTS.add(event);
        InitLog.class.notifyAll();
        return EVENTS.size();
    }

    public static synchronized List<String> events() {
        return List.copyOf(EVENTS);
    }

    public static synchronized void reset() {
        EVENTS.clear();
        gate = new CountDownLatch(1);
    }

    // Lets a test hold a static initializer in progress until it calls openGate().
    public static void awaitGate() {
        CountDownLatch current;
        synchronized (InitLog.class) {
            current = gate;
        }
        try {
            if (!current.await(WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("gate not opened within " + WAIT);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public static synchronized void openGate() {
        gate.countDown();
    }

    public static synchronized void awaitEvent(String event) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (!EVENTS.contains(event)) {
            long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (left <= 0) {
                throw new IllegalStateException(event + " not recorded within " + WAIT);
            }
            InitLog.class.wait(left);
        }
    }

    // javac options so in-memory sources can import this class: its own class-path root, named explicitly.
    public static String[] compilerOptions() {
        try {
            Path root = Path.of(InitLog.class
                    .getProtectionDomain()
                    .getCodeSource()
                    .getLocation()
                    .toURI());
            return new String[] {"-classpath", root.toString()};
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
