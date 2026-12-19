package dev.interview.concurrency.m11.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import dev.interview.concurrency.m11.s01.Speedup;
import dev.interview.concurrency.support.ChildJvm;
import dev.interview.concurrency.support.InMemoryCompiler;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Claims of the M11 question bank (Q11.01 to Q11.08 so far). Output questions run their Q11_mm main in a child JVM,
// so the thread names and the JVM exit are those of a real program, not of the test runner.
class Q11OutputsTest {

    @Test
    @DisplayName("Q11.02 · Amdahl: four equal calls taking 150 of 200 ms, run in parallel, give 2.29x and 87.5 ms")
    void q11_02() {
        double speedup = Speedup.amdahl(0.75, 4);

        assertThat(speedup).isCloseTo(2.2857, within(0.0001));
        assertThat(200 / speedup).isCloseTo(87.5, within(0.0001));
        assertThat(Speedup.amdahl(0.75, 1_000_000)).isLessThan(Speedup.amdahlCeiling(0.75));
        assertThat(Speedup.amdahlCeiling(0.75)).isCloseTo(4.0, within(0.0001));
    }

    @Test
    @DisplayName("Q11.03 · run() prints main and leaves the thread NEW; start() prints worker; a second start() throws")
    void q11_03() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q11_03.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "task runs on main",
                        "after run(): NEW",
                        "task runs on worker",
                        "after start() and join(): TERMINATED",
                        "second start(): java.lang.IllegalThreadStateException");
    }

    @Test
    @DisplayName("Q11.04 · a Runnable lambda cannot throw a checked exception; a Callable lambda can")
    void q11_04_checkedExceptions() {
        InMemoryCompiler.Result runnable = InMemoryCompiler.compile(Map.of("Tasks", """
                import java.io.IOException;
                import java.util.concurrent.Callable;
                class Tasks {
                    static String load() throws IOException { return "rows"; }
                    Runnable asRunnable = () -> load();
                }
                """));
        InMemoryCompiler.Result callable = InMemoryCompiler.compile(Map.of("Tasks", """
                import java.io.IOException;
                import java.util.concurrent.Callable;
                class Tasks {
                    static String load() throws IOException { return "rows"; }
                    Callable<String> asCallable = () -> load();
                }
                """));

        assertThat(runnable.errorCodes()).containsExactly("compiler.err.unreported.exception.need.to.catch.or.throw");
        assertThat(runnable.diagnostics().getFirst().getMessage(null))
                .isEqualTo("unreported exception java.io.IOException; must be caught or declared to be thrown");
        assertThat(callable.success()).isTrue();
    }

    @Test
    @DisplayName("Q11.04 · submit(Runnable) gives a Future whose get() returns null; a Callable's exception comes back"
            + " wrapped in ExecutionException")
    void q11_04_submit() throws Exception {
        AtomicReference<String> ranOn = new AtomicReference<>();
        Callable<String> failing = () -> {
            throw new IOException("rate service down");
        };

        try (ExecutorService pool = Executors.newFixedThreadPool(1)) {
            Future<?> fromRunnable =
                    pool.submit(() -> ranOn.set(Thread.currentThread().getName()));
            Future<String> fromCallable = pool.submit(failing);

            assertThat(fromRunnable.get(5, TimeUnit.SECONDS)).isNull();
            assertThat(ranOn.get()).startsWith("pool-").endsWith("-thread-1");
            assertThatThrownBy(() -> fromCallable.get(5, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOf(IOException.class)
                    .hasMessage("rate service down");
        }
    }

    @Test
    @DisplayName("Q11.05 · main is a user thread; setDaemon only before start(); the JVM waits for report, not for"
            + " heartbeat")
    void q11_05() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q11_05.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "main is daemon: false",
                        "main.setDaemon(true): IllegalThreadStateException",
                        "heartbeat inherits daemon: false",
                        "main returns",
                        "report written, main alive: false");
    }

    @Test
    @DisplayName("Q11.06 · setPriority rejects values outside 1 to 10 and is capped by the thread group's maximum")
    void q11_06() {
        ThreadGroup batch = new ThreadGroup("batch");
        batch.setMaxPriority(4);
        Thread inBatch = new Thread(batch, () -> {}, "nightly");
        Thread plain = new Thread(() -> {}, "plain");

        inBatch.setPriority(Thread.MAX_PRIORITY);

        assertThat(inBatch.getPriority()).isEqualTo(4);
        assertThatThrownBy(() -> plain.setPriority(11)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plain.setPriority(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Q11.07 · sleeping TIMED_WAITING, in wait() WAITING, entering a held monitor BLOCKED, in a socket"
            + " read RUNNABLE, ended TERMINATED")
    void q11_07() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q11_07.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "sleeper: TIMED_WAITING",
                        "waiter: WAITING",
                        "contender: BLOCKED",
                        "reader: RUNNABLE",
                        "finished: TERMINATED");
    }
}
