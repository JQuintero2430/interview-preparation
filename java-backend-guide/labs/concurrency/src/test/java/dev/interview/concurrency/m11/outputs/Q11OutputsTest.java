package dev.interview.concurrency.m11.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import dev.interview.concurrency.m11.s01.Speedup;
import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.support.ChildJvm;
import dev.interview.concurrency.support.InMemoryCompiler;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Claims of the M11 question bank (Q11.01 to Q11.16 so far). Output questions run their Q11_mm main in a child JVM,
// so the thread names and the JVM exit are those of a real program, not of the test runner.
class Q11OutputsTest {

    private static final Duration BOUND = Duration.ofSeconds(2);
    private static final Duration PATIENCE = Duration.ofSeconds(5);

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

    @Test
    @DisplayName("Q11.10 · an export that swallows InterruptedException keeps writing pages after cancel(true)")
    void q11_10_swallowing() throws Exception {
        AtomicInteger written = new AtomicInteger();
        List<String> log = new CopyOnWriteArrayList<>();
        Runnable export =
                new Q11_10.SwallowingExport(page -> written.incrementAndGet(), 300, Duration.ofMillis(5), log::add);
        ExecutorService pool = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("export").daemon(true).factory());
        try {
            Future<?> job = pool.submit(export);
            Awaitility.await().atMost(PATIENCE).until(() -> written.get() >= 3);

            assertThat(job.cancel(true)).isTrue();
            int atCancel = written.get();

            assertThat(job.isCancelled()).isTrue();
            Awaitility.await().atMost(PATIENCE).until(() -> written.get() > atCancel + 5); // still writing
            assertThat(log)
                    .first()
                    .asString()
                    .startsWith("export interrupted at page ")
                    .endsWith(", continuing");
        } finally {
            pool.shutdown();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue(); // only when its 300 pages are done
        }
    }

    @Test
    @DisplayName("Q11.10 · the cancellable export stops within 2 s of cancel(true), at most one page later")
    void q11_10_cancellable() throws Exception {
        AtomicInteger written = new AtomicInteger();
        List<String> log = new CopyOnWriteArrayList<>();
        Runnable export = new Q11_10.CancellableExport(
                page -> written.incrementAndGet(), 1_000_000, Duration.ofMillis(5), log::add);
        ExecutorService pool = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("export").daemon(true).factory());
        try {
            Future<?> job = pool.submit(export);
            Awaitility.await().atMost(PATIENCE).until(() -> written.get() >= 3);
            int beforeCancel = written.get();

            assertThat(job.cancel(true)).isTrue();
            pool.shutdown();

            assertThat(pool.awaitTermination(BOUND.toMillis(), TimeUnit.MILLISECONDS))
                    .isTrue();
            assertThat(written.get()).isBetween(beforeCancel, beforeCancel + 2); // a page in flight may finish
            assertThat(log).containsExactly("export cancelled: sleep interrupted");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @SuppressWarnings("removal")
    @DisplayName(
            "Q11.11 · Thread.stop() compiles with a removal warning and always throws UnsupportedOperationException")
    void q11_11_stop() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        Thread worker = Thread.ofPlatform().name("worker").daemon(true).start(() -> awaitQuietly(release));
        try {
            assertThatThrownBy(worker::stop).isExactlyInstanceOf(UnsupportedOperationException.class);
            assertThat(worker.isAlive()).isTrue(); // nothing happened to the target
            assertThatThrownBy(() -> Thread.currentThread().stop())
                    .isExactlyInstanceOf(UnsupportedOperationException.class);
        } finally {
            release.countDown();
            assertThat(worker.join(BOUND)).isTrue();
        }

        InMemoryCompiler.Result halt = InMemoryCompiler.compile(Map.of("Halt", """
                class Halt {
                    void halt(Thread worker) { worker.stop(); }
                }
                """), "-Xlint:removal");
        assertThat(halt.success()).isTrue();
        assertThat(halt.diagnostics())
                .extracting(d -> d.getCode())
                .containsExactly("compiler.warn.has.been.deprecated.for.removal");
    }

    @Test
    @DisplayName("Q11.11 · Thread.suspend() and ThreadGroup.stop() no longer exist: cannot find symbol")
    void q11_11_removed() {
        InMemoryCompiler.Result legacy = InMemoryCompiler.compile(Map.of("Legacy", """
                class Legacy {
                    void pause(Thread worker) { worker.suspend(); }
                    void stopAll(ThreadGroup group) { group.stop(); }
                }
                """));

        assertThat(legacy.errorCodes())
                .containsExactly("compiler.err.cant.resolve.location.args", "compiler.err.cant.resolve.location.args");
        assertThat(legacy.diagnostics())
                .extracting(d -> d.getMessage(null))
                .allMatch(message -> message.startsWith("cannot find symbol"));
    }

    @Test
    @DisplayName("Q11.11 · ThreadGroup.interrupt() still interrupts the live threads of the group")
    void q11_11_groupInterrupt() throws InterruptedException {
        ThreadGroup batch = new ThreadGroup("batch");
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread sleeper = new Thread(batch, () -> {
            try {
                Thread.sleep(Duration.ofMinutes(1));
            } catch (InterruptedException e) {
                thrown.set(e);
            }
        });
        sleeper.setDaemon(true);
        sleeper.start();
        ThreadStates.awaitState(sleeper, Thread.State.TIMED_WAITING);

        batch.interrupt();

        assertThat(sleeper.join(BOUND)).isTrue();
        assertThat(thrown.get()).isInstanceOf(InterruptedException.class);
    }

    @Test
    @DisplayName("Q11.12 · prints plain int between 2 and 20000, synchronized: 20000, AtomicInteger: 20000")
    void q11_12() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q11_12.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).hasSize(3);
        assertThat(result.lines().get(0)).matches("plain int: \\d+");
        assertThat(Integer.parseInt(result.lines().get(0).substring("plain int: ".length())))
                .isBetween(2, 20_000); // permitted set only: whether updates are lost on this run is not asserted
        assertThat(result.lines().subList(1, 3)).containsExactly("synchronized: 20000", "AtomicInteger: 20000");
    }

    @RepeatedTest(20)
    @DisplayName("Q11.12 · over repeated runs the plain total stays in 2..20000 and both fixes are always 20000")
    void q11_12_repeated() throws InterruptedException {
        Q11_12.Totals totals = Q11_12.countOnce();

        assertThat(totals.plain()).isBetween(2, 20_000);
        assertThat(totals.locked()).isEqualTo(20_000);
        assertThat(totals.atomic()).isEqualTo(20_000);
    }

    @Test
    @DisplayName("Q11.15 · a synchronized constructor, synchronized on an int and synchronized (null) do not compile")
    void q11_15_compile() {
        InMemoryCompiler.Result result = InMemoryCompiler.compile(Map.of("Hits", """
                class Hits {
                    private int hits;
                    synchronized Hits() {}
                    void a() { synchronized (hits) { hits++; } }
                    void b() { synchronized (null) { hits++; } }
                }
                """));

        assertThat(result.errorCodes())
                .containsExactly(
                        "compiler.err.mod.not.allowed.here",
                        "compiler.err.type.found.req",
                        "compiler.err.type.found.req");
        assertThat(result.diagnostics())
                .extracting(d -> d.getMessage(null))
                .containsExactly(
                        "modifier synchronized not allowed here",
                        "unexpected type\n  required: reference\n  found:    int",
                        "unexpected type\n  required: reference\n  found:    <nulltype>");
    }

    @Test
    @DisplayName("Q11.15 · prints the field-locked tally between 2 and 20000 and the final-locked count 20000")
    void q11_15() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q11_15.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).hasSize(2);
        assertThat(result.lines().get(0)).matches("locked on the tally field: \\d+");
        assertThat(Integer.parseInt(result.lines().get(0).substring("locked on the tally field: ".length())))
                .isBetween(2, 20_000);
        assertThat(result.lines().get(1)).isEqualTo("locked on a final object: 20000");
    }

    @RepeatedTest(20)
    @DisplayName("Q11.15 · over repeated runs the field-locked tally stays in 2..20000 and the final lock gives 20000")
    void q11_15_repeated() throws InterruptedException {
        Q11_15.Visits visits = new Q11_15.Visits();

        Q11_15.twoThreads(visits::recordWithFieldLock);
        Q11_15.twoThreads(visits::recordWithFinalLock);

        assertThat(visits.tallyCount()).isBetween(2, 20_000);
        assertThat(visits.guardedCount()).isEqualTo(20_000);
    }

    @Test
    @DisplayName("Q11.16 · holding one TicketCounter's monitor blocks issue() on it but not on a second instance")
    void q11_16_staticField() throws InterruptedException {
        Q11_16.TicketCounter first = new Q11_16.TicketCounter();
        Q11_16.TicketCounter second = new Q11_16.TicketCounter();
        Q11_16.TicketCounter.reset();

        Thread same;

        synchronized (first) { // what a thread inside first.issue() holds
            Thread other = Thread.ofPlatform().daemon(true).start(second::issue);
            assertThat(other.join(BOUND))
                    .as("second.issue() ran while first was locked")
                    .isTrue();

            same = Thread.ofPlatform().daemon(true).start(first::issue);
            ThreadStates.awaitState(same, Thread.State.BLOCKED);
        }
        assertThat(same.join(BOUND)).isTrue();
        assertThat(Q11_16.TicketCounter.issuedSoFar()).isEqualTo(2);
    }

    @RepeatedTest(20)
    @DisplayName("Q11.16 · two TicketCounters issue at most 20000 tickets; two FixedTicketCounters exactly 20000")
    void q11_16_counts() throws InterruptedException {
        Q11_16.TicketCounter.reset();
        Q11_16.FixedTicketCounter.reset();

        issueFromTwoInstances(Q11_16.TicketCounter::new, Q11_16.TicketCounter::issue);
        issueFromTwoInstances(Q11_16.FixedTicketCounter::new, Q11_16.FixedTicketCounter::issue);

        assertThat(Q11_16.TicketCounter.issuedSoFar()).isBetween(2, 20_000); // permitted set only
        assertThat(Q11_16.FixedTicketCounter.issuedSoFar()).isEqualTo(20_000);
    }

    @Test
    @DisplayName("Q11.16 · a \"LOCK\" literal in another class is the same monitor as InvoiceNumbers' lock")
    void q11_16_stringLiteral() throws InterruptedException {
        Q11_16.InvoiceNumbers invoices = new Q11_16.InvoiceNumbers();
        Q11_16.FixedInvoiceNumbers fixed = new Q11_16.FixedInvoiceNumbers();
        Thread blocked;

        synchronized ("LOCK") { // this test class's own literal
            blocked = Thread.ofPlatform().daemon(true).start(invoices::take);
            ThreadStates.awaitState(blocked, Thread.State.BLOCKED);

            Thread free = Thread.ofPlatform().daemon(true).start(fixed::take);
            assertThat(free.join(BOUND)).as("the private lock is not shared").isTrue();
        }
        assertThat(blocked.join(BOUND)).isTrue();
    }

    private static <T> void issueFromTwoInstances(Supplier<T> factory, ToIntFunction<T> issue)
            throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 2; t++) {
            T counter = factory.get();
            threads.add(Thread.ofPlatform().daemon(true).start(() -> {
                awaitQuietly(go);
                for (int i = 0; i < 10_000; i++) {
                    issue.applyAsInt(counter);
                }
            }));
        }
        go.countDown();
        for (Thread thread : threads) {
            assertThat(thread.join(Duration.ofSeconds(10))).isTrue();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
