package dev.interview.jvm.m08.s04;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// Two classes whose static initializers read each other's static field, started from two threads.
// Run it only in its own JVM: the two threads never finish, so main reports what it sees and ends the process.
public final class ClassInitDeadlock {

    private static final Duration PATIENCE = Duration.ofSeconds(2);
    // Makes both initializers be in progress before either reads the other class: the deadlock is the point here.
    private static final CyclicBarrier BOTH_STARTED = new CyclicBarrier(2);

    private ClassInitDeadlock() {}

    static final class Left {
        static final int VALUE;

        static {
            awaitOtherInitializer();
            VALUE = Right.VALUE + 1; // needs Right initialized, which another thread is doing
        }
    }

    static final class Right {
        static final int VALUE;

        static {
            awaitOtherInitializer();
            VALUE = Left.VALUE + 1; // needs Left initialized, which another thread is doing
        }
    }

    public static void main(String[] args) throws InterruptedException, IOException {
        Thread left = Thread.ofPlatform().name("init-left").daemon().start(() -> System.out.println(Left.VALUE));
        Thread right = Thread.ofPlatform().name("init-right").daemon().start(() -> System.out.println(Right.VALUE));
        left.join(PATIENCE);
        right.join(PATIENCE);
        report(left);
        report(right);
        long[] deadlocked = ManagementFactory.getThreadMXBean().findDeadlockedThreads();
        System.out.println("findDeadlockedThreads=" + (deadlocked == null ? 0 : deadlocked.length));
        threadDumpOf("init-").forEach(line -> System.out.println("dump: " + line));
        System.exit(0); // the stuck threads would otherwise keep running until the process is killed
    }

    private static void report(Thread thread) {
        StackTraceElement[] stack = thread.getStackTrace();
        String top = stack.length == 0 ? "none" : stack[0].toString();
        System.out.println(
                thread.getName() + " alive=" + thread.isAlive() + " state=" + thread.getState() + " top=" + top);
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

    private static void awaitOtherInitializer() {
        try {
            BOTH_STARTED.await(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (BrokenBarrierException | TimeoutException e) {
            throw new IllegalStateException(e);
        }
    }
}
