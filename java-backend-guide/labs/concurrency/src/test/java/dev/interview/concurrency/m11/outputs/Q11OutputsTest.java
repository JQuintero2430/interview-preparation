package dev.interview.concurrency.m11.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import dev.interview.concurrency.m11.s01.Speedup;
import dev.interview.concurrency.m11.s07.GuardedBuffer;
import dev.interview.concurrency.m11.s11.ReportHandler;
import dev.interview.concurrency.m11.s11.Request;
import dev.interview.concurrency.m11.s11.RequestHandler;
import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.support.ChildJvm;
import dev.interview.concurrency.support.InMemoryCompiler;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Claims of the M11 question bank (Q11.01 to Q11.30). Output questions run their Q11_mm main in a child JVM,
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

    @Test
    @DisplayName("Q11.18 · two consumers wait on an empty IfBuffer; one put wakes both, one takes the item and the"
            + " other throws NoSuchElementException")
    void q11_18_ifConsumers() throws InterruptedException {
        Q11_18.IfBuffer<String> buffer = new Q11_18.IfBuffer<>(4);
        List<String> outcomes = new CopyOnWriteArrayList<>();
        Thread first = recordOutcome(() -> "took " + buffer.take(), outcomes);
        Thread second = recordOutcome(() -> "took " + buffer.take(), outcomes);
        ThreadStates.awaitState(first, Thread.State.WAITING);
        ThreadStates.awaitState(second, Thread.State.WAITING);

        buffer.put("order-1");

        assertThat(first.join(BOUND)).isTrue();
        assertThat(second.join(BOUND)).isTrue();
        assertThat(outcomes).containsExactlyInAnyOrder("took order-1", "NoSuchElementException");
        assertThat(buffer.size()).isZero();
    }

    @Test
    @DisplayName("Q11.18 · two producers wait on a full IfBuffer of capacity 1; one take wakes both and the buffer"
            + " ends up holding 2 items")
    void q11_18_ifProducers() throws InterruptedException {
        Q11_18.IfBuffer<String> buffer = new Q11_18.IfBuffer<>(1);
        buffer.put("order-1");
        List<String> outcomes = new CopyOnWriteArrayList<>();
        Thread first = recordOutcome(() -> put(buffer, "order-2"), outcomes);
        Thread second = recordOutcome(() -> put(buffer, "order-3"), outcomes);
        ThreadStates.awaitState(first, Thread.State.WAITING);
        ThreadStates.awaitState(second, Thread.State.WAITING);

        assertThat(buffer.take()).isEqualTo("order-1");

        assertThat(first.join(BOUND)).isTrue();
        assertThat(second.join(BOUND)).isTrue();
        assertThat(outcomes).containsExactlyInAnyOrder("put order-2", "put order-3");
        assertThat(buffer.size()).isEqualTo(2);
    }

    @Test
    @DisplayName("Q11.18 · with while (GuardedBuffer) the consumer that finds the buffer empty waits again")
    void q11_18_whileConsumers() throws InterruptedException {
        GuardedBuffer<String> buffer = new GuardedBuffer<>(4);
        List<String> outcomes = new CopyOnWriteArrayList<>();
        Thread first = recordOutcome(() -> "took " + buffer.take(), outcomes);
        Thread second = recordOutcome(() -> "took " + buffer.take(), outcomes);
        ThreadStates.awaitState(first, Thread.State.WAITING);
        ThreadStates.awaitState(second, Thread.State.WAITING);

        buffer.put("order-1");

        Awaitility.await().atMost(BOUND).until(() -> first.isAlive() != second.isAlive());
        Thread stillWaiting = first.isAlive() ? first : second;
        ThreadStates.awaitState(stillWaiting, Thread.State.WAITING);
        assertThat(outcomes).containsExactly("took order-1");

        stillWaiting.interrupt(); // the only way out for it: nothing else will ever be put
        assertThat(stillWaiting.join(BOUND)).isTrue();
        assertThat(outcomes).containsExactly("took order-1", "InterruptedException");
    }

    @RepeatedTest(20)
    @DisplayName("Q11.20 · readers that pass the latch's await() see every entry the warm-up thread wrote before"
            + " countDown()")
    void q11_20_latchEdge() throws InterruptedException {
        Q11_20.WarmCache cache = new Q11_20.WarmCache();
        Map<String, Integer> source = new HashMap<>();
        for (int i = 0; i < 1_000; i++) {
            source.put("sku-" + i, i);
        }
        List<String> seen = new CopyOnWriteArrayList<>();
        List<Thread> readers = new ArrayList<>();
        for (int r = 0; r < 4; r++) {
            readers.add(recordOutcome(() -> cache.size() + " entries, sku-999 = " + cache.price("sku-999"), seen));
        }
        for (Thread reader : readers) {
            ThreadStates.awaitState(reader, Thread.State.WAITING); // each one is parked in await()
        }

        Thread warmer = Thread.ofPlatform().daemon(true).start(() -> cache.warm(source));

        assertThat(warmer.join(BOUND)).isTrue();
        for (Thread reader : readers) {
            assertThat(reader.join(BOUND)).isTrue();
        }
        assertThat(seen).hasSize(4).containsOnly("1000 entries, sku-999 = 999");
    }

    @Test
    @DisplayName("Q11.21 · with a volatile flag the program prints: volatile flag: worker stopped")
    void q11_21_volatile() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q11_21.class.getName(), List.of(), List.of("volatile"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).containsExactly("volatile flag: worker stopped");
    }

    @Test
    @DisplayName("Q11.21 · with a plain flag the program prints one line of the permitted set and the JVM exits")
    void q11_21_plain() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q11_21.class.getName(), List.of(), List.of("plain"));

        assertThat(result.exitCode()).isZero(); // the worker is a daemon, so a loop that never ends cannot hold the JVM
        assertThat(result.lines()).hasSize(1);
        assertThat(result.lines().getFirst()).isIn("plain flag: worker stopped", "plain flag: worker still running");
    }

    @Test
    @DisplayName("Q11.25 · broken, volatile and holder versions each construct once for 8 threads that call"
            + " getInstance() together (the broken one may also return null); the holder constructs nothing before the"
            + " first call")
    void q11_25_constructOnce() throws Exception {
        assertThat(Q11_25.HolderRateTable.CONSTRUCTIONS).hasValue(0); // loading the outer class did not build it

        List<Q11_25.BrokenRateTable> broken = callTogether(8, Q11_25.BrokenRateTable::getInstance);
        List<Q11_25.VolatileRateTable> fixed = callTogether(8, Q11_25.VolatileRateTable::getInstance);
        List<Q11_25.HolderRateTable> holder = callTogether(8, Q11_25.HolderRateTable::getInstance);

        // The broken version's second racy read may legally return null; every non-null result is the one instance,
        // and the constructing thread always gets it.
        List<Q11_25.BrokenRateTable> brokenNonNull =
                broken.stream().filter(Objects::nonNull).toList();
        assertThat(broken).hasSize(8);
        assertThat(brokenNonNull)
                .isNotEmpty()
                .allSatisfy(table -> assertThat(table).isSameAs(brokenNonNull.getFirst()));
        assertThat(fixed).hasSize(8).allSatisfy(table -> assertThat(table).isSameAs(fixed.getFirst()));
        assertThat(holder).hasSize(8).allSatisfy(table -> assertThat(table).isSameAs(holder.getFirst()));
        assertThat(Q11_25.BrokenRateTable.CONSTRUCTIONS).hasValue(1); // the lock half of the broken idiom works
        assertThat(Q11_25.VolatileRateTable.CONSTRUCTIONS).hasValue(1);
        assertThat(Q11_25.HolderRateTable.CONSTRUCTIONS).hasValue(1);
        assertThat(fixed.getFirst().centsPer("EUR")).isEqualTo(108L);
        assertThat(holder.getFirst().centsPer("GBP")).isEqualTo(127L);
    }

    @Test
    @DisplayName("Q11.26 · the replayed reading sees limit=0 and unit=null; after the constructor and for the next"
            + " reading the alarm sees 80 and celsius")
    void q11_26() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q11_26.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "onReading(75): limit=0, unit=null",
                        "after constructor: limit=80, unit=celsius",
                        "onReading(85): limit=80, unit=celsius");
    }

    @Test
    @DisplayName("Q11.26 · a superclass constructor calling an override reads a computed final field as null and a"
            + " constant-variable final field as its constant")
    void q11_26_superclassConstructor() {
        assertThat(Q11_26.computedLabelDescription()).isEqualTo("label=null");
        assertThat(Q11_26.constantLabelDescription()).isEqualTo("label=gauge");
    }

    @Test
    @DisplayName("Q11.28 · on a two-thread pool, two tenantless requests through HeaderTenantFilter read the tenants"
            + " that the previous requests left on the two threads")
    void q11_28_headerFilterLeaks() throws Exception {
        assertThat(tenantlessAfterTwoTenants(Q11_28.HeaderTenantFilter::new))
                .containsExactlyInAnyOrder("report /shared/r-17 for acme", "report /shared/r-17 for globex");
    }

    @Test
    @DisplayName("Q11.28 · with ScopedTenantFilter the same tenantless requests see no tenant")
    void q11_28_scopedFilter() throws Exception {
        assertThat(tenantlessAfterTwoTenants(Q11_28.ScopedTenantFilter::new))
                .containsExactly("report /shared/r-17 for <no tenant>", "report /shared/r-17 for <no tenant>");
    }

    @Test
    @DisplayName(
            "Q11.29 · 1.25 ms of 10 ms under one lock caps throughput at 800 requests/s (8x one thread),"
                    + " reached with 8 threads, about 8 of 32 cores busy, 80 ms per request at 64 threads; 0.1 ms raises the cap to 100x")
    void q11_29() {
        double requestMillis = 10.0;
        double lockedMillis = 1.25;
        double oneThreadPerSecond = 1_000 / requestMillis;
        double lockCapPerSecond = 1_000 / lockedMillis;

        assertThat(oneThreadPerSecond).isCloseTo(100.0, within(1e-9));
        assertThat(lockCapPerSecond).isCloseTo(800.0, within(1e-9));
        assertThat(lockCapPerSecond / oneThreadPerSecond).isCloseTo(8.0, within(1e-9)); // threads that saturate it
        assertThat(Speedup.amdahlCeiling(1 - lockedMillis / requestMillis)).isCloseTo(8.0, within(1e-9));
        assertThat(lockCapPerSecond * requestMillis / 1_000 / 32).isCloseTo(0.25, within(1e-9)); // cores busy
        assertThat(Speedup.amdahlCeiling(1 - 0.1 / requestMillis)).isCloseTo(100.0, within(1e-9));
        assertThat(32 * oneThreadPerSecond).isCloseTo(3_200.0, within(1e-9)); // then the 32 cores are the limit
        assertThat(64 / lockCapPerSecond * 1_000).isCloseTo(80.0, within(1e-9)); // ms per request with 64 threads
    }

    // Two requests with tenants, then two without, on a two-thread pool. Each pair meets at a barrier inside the
    // handler, so the two requests of a pair must run on the pool's two different threads: every thread serves one
    // tenant request first and one tenantless request after it, whatever the scheduler does.
    private static List<String> tenantlessAfterTwoTenants(Function<RequestHandler, RequestHandler> filter)
            throws Exception {
        CyclicBarrier pair = new CyclicBarrier(2);
        RequestHandler reports = new ReportHandler();
        RequestHandler chain = filter.apply(request -> {
            try {
                pair.await(PATIENCE.toSeconds(), TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("the two requests of a pair did not meet", e);
            }
            return reports.handle(request);
        });
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            servePair(pool, chain, new Request("acme", "/invoices"), new Request("globex", "/invoices"));
            return servePair(pool, chain, new Request(null, "/shared/r-17"), new Request(null, "/shared/r-17"));
        }
    }

    private static List<String> servePair(ExecutorService pool, RequestHandler chain, Request first, Request second)
            throws Exception {
        Future<String> a = pool.submit(() -> chain.handle(first));
        Future<String> b = pool.submit(() -> chain.handle(second));
        return List.of(a.get(PATIENCE.toSeconds(), TimeUnit.SECONDS), b.get(PATIENCE.toSeconds(), TimeUnit.SECONDS));
    }

    // Starts the given number of threads, releases them together at a barrier, and returns what each call returned.
    private static <T> List<T> callTogether(int threads, Callable<T> call) throws Exception {
        CyclicBarrier start = new CyclicBarrier(threads);
        List<Future<T>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await(PATIENCE.toSeconds(), TimeUnit.SECONDS);
                    return call.call();
                }));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(PATIENCE.toSeconds(), TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private static Thread recordOutcome(Callable<String> action, List<String> outcomes) {
        return Thread.ofPlatform().daemon(true).start(() -> {
            try {
                outcomes.add(action.call());
            } catch (Exception e) {
                outcomes.add(e.getClass().getSimpleName());
            }
        });
    }

    private static String put(Q11_18.IfBuffer<String> buffer, String item) throws InterruptedException {
        buffer.put(item);
        return "put " + item;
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
