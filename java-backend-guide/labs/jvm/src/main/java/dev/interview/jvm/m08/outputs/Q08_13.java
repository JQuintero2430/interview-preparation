package dev.interview.jvm.m08.outputs;

import java.io.IOException;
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
    private static final CountDownLatch SUB_REQUESTED = new CountDownLatch(1);

    private Q08_13() {}

    static class Shape {
        static final Shape EMPTY;

        static {
            BASE_STARTED.countDown();
            // Holds Shape's initialization open until the other thread has asked for EmptyShape: on a busy machine
            // the same window opens by itself.
            pause(SUB_REQUESTED);
            EMPTY = new EmptyShape(); // needs EmptyShape initialized
        }
    }

    static final class EmptyShape extends Shape {}

    public static void main(String[] args) throws InterruptedException, IOException {
        Thread base = Thread.ofPlatform().name("init-shape").daemon().start(() -> System.out.println(Shape.EMPTY));
        Thread sub = Thread.ofPlatform().name("init-empty-shape").daemon().start(() -> {
            pause(BASE_STARTED);
            SUB_REQUESTED.countDown();
            System.out.println(new EmptyShape()); // initializing EmptyShape first initializes Shape
        });
        base.join(PATIENCE);
        sub.join(PATIENCE);
        System.out.println(base.getName() + " alive=" + base.isAlive() + " state=" + base.getState());
        System.out.println(sub.getName() + " alive=" + sub.isAlive() + " state=" + sub.getState());
        threadDumpOf("init-").forEach(line -> System.out.println("dump: " + line));
        System.exit(0); // the stuck threads would otherwise keep running until the process is killed
    }

    // Waits for the latch, then a little longer, so that the other thread is inside its class-initialization request.
    private static void pause(CountDownLatch latch) {
        try {
            latch.await(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
            Thread.sleep(200);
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
