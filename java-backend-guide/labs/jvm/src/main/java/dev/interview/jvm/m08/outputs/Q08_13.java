package dev.interview.jvm.m08.outputs;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Q08.13: the usual production shape of a class-initialization deadlock. A superclass's static initializer creates an
// instance of its own subclass, and another thread uses the subclass first. Run it only in its own JVM: the two
// threads never finish, so main reports what it sees and ends the process.
public final class Q08_13 {

    private static final Duration PATIENCE = Duration.ofSeconds(2);
    private static final CountDownLatch BASE_STARTED = new CountDownLatch(1);
    private static final String SUB_THREAD = "init-empty-shape";
    private static final String WAITING_FOR = "waiting on the Class initialization monitor for ";

    private Q08_13() {}

    static class Shape {
        static final Shape EMPTY;

        static {
            BASE_STARTED.countDown();
            // Holds Shape's initialization open until the other thread waits for Shape, which it does only after it
            // has started initializing EmptyShape: on a busy machine the same window opens by itself.
            awaitDumpLine(SUB_THREAD, WAITING_FOR + Shape.class.getName());
            EMPTY = new EmptyShape(); // needs EmptyShape initialized
        }
    }

    static final class EmptyShape extends Shape {}

    public static void main(String[] args) throws InterruptedException, IOException {
        Thread base = Thread.ofPlatform().name("init-shape").daemon().start(() -> System.out.println(Shape.EMPTY));
        Thread sub = Thread.ofPlatform().name(SUB_THREAD).daemon().start(() -> {
            await(BASE_STARTED); // from here on, Shape is being initialized by the other thread
            System.out.println(new EmptyShape()); // initializing EmptyShape first initializes Shape
        });
        base.join(PATIENCE);
        sub.join(PATIENCE);
        System.out.println(base.getName() + " alive=" + base.isAlive() + " state=" + base.getState());
        System.out.println(sub.getName() + " alive=" + sub.isAlive() + " state=" + sub.getState());
        threadDumpOf("init-").forEach(line -> System.out.println("dump: " + line));
        System.exit(0); // the stuck threads would otherwise keep running until the process is killed
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // Polls the thread dump until the thread shows the line, or PATIENCE runs out (main then reports no deadlock).
    // Each jcmd run takes long enough to pace the loop, so it needs no sleep.
    private static void awaitDumpLine(String threadName, String suffix) {
        long deadline = System.nanoTime() + PATIENCE.toNanos();
        try {
            while (System.nanoTime() < deadline) {
                if (threadDumpOf(threadName).stream().anyMatch(line -> line.endsWith(suffix))) {
                    return;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // What an operator sees: `jcmd <pid> Thread.print` run against this process, keeping only the named threads.
    private static List<String> threadDumpOf(String threadPrefix) throws IOException, InterruptedException {
        Path jcmd = Path.of(System.getProperty("java.home"), "bin", "jcmd");
        ProcessBuilder builder = new ProcessBuilder(
                        jcmd.toString(), Long.toString(ProcessHandle.current().pid()), "Thread.print")
                .redirectErrorStream(true);
        builder.environment().remove("JAVA_TOOL_OPTIONS");
        Process process = builder.start();
        String dump = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        return dump.lines()
                .dropWhile(line -> !line.startsWith("\"" + threadPrefix))
                .takeWhile(line -> !line.startsWith("\"") || line.startsWith("\"" + threadPrefix))
                .filter(line -> !line.isBlank())
                .toList();
    }
}
