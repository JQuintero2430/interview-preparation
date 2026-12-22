package dev.interview.concurrency.m11.ex4;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

// Exercise 11.4, criteria 2, 3 and 5: ContextualExecutor hands each task the context of its submitter, never a
// previous task's, and keeps the task's exception and interruption intact. Every test runs against both holders. The
// deterministic tests use a one-thread pool, so every task runs on the same worker, one after the other.
class ContextualExecutorTest {

    private static final long BOUND = 5;
    private static final RequestContext ACME = new RequestContext("acme", "alice");
    private static final RequestContext GLOBEX = new RequestContext("globex", "bob");

    static Stream<Implementation> implementations() {
        return Implementation.both();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (2) a task sees the context captured at submission, on a worker that last ran another"
            + " tenant's task")
    void taskSeesTheContextCapturedAtSubmission(Implementation impl) throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor(daemons())) {
            ContextualExecutor executor = impl.over(pool);
            Callable<Seen> observe = () -> Seen.now(impl);

            Future<Seen> first = impl.callWith(ACME, () -> executor.submit(observe));
            Future<Seen> second = impl.callWith(GLOBEX, () -> executor.submit(observe));

            Seen acmeTask = first.get(BOUND, TimeUnit.SECONDS);
            Seen globexTask = second.get(BOUND, TimeUnit.SECONDS);
            assertThat(acmeTask.context()).containsSame(ACME);
            assertThat(globexTask.context()).containsSame(GLOBEX); // the very instance the submitter held
            assertThat(globexTask.thread()).isSameAs(acmeTask.thread()); // the same pooled worker
        }
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (2) with 8 submitters and 4 workers, every task sees exactly its submitter's context"
            + " (20 rounds)")
    void everyTaskSeesItsSubmittersContext(Implementation impl) throws Exception {
        int submitters = 8;
        int tasksEach = 50;
        for (int round = 0; round < 20; round++) {
            try (ExecutorService workers = Executors.newFixedThreadPool(4, daemons());
                    ExecutorService clients = Executors.newFixedThreadPool(submitters, daemons())) {
                ContextualExecutor executor = impl.over(workers);
                CyclicBarrier start = new CyclicBarrier(submitters);
                List<Future<Integer>> mismatches = new ArrayList<>();
                for (int s = 0; s < submitters; s++) {
                    RequestContext context = new RequestContext("tenant-" + s, "user-" + s);
                    mismatches.add(clients.submit(() -> impl.callWith(
                            context, () -> submitAndCountMismatches(impl, executor, start, context, tasksEach))));
                }
                for (Future<Integer> submitter : mismatches) {
                    assertThat(submitter.get(BOUND, TimeUnit.SECONDS)).isZero();
                }
            }
        }
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (2) invokeAll and invokeAny reach execute too, so their tasks see the submitter's context")
    void invokeAllAndInvokeAnyCarryTheContext(Implementation impl) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2, daemons())) {
            ContextualExecutor executor = impl.over(pool);
            Callable<Seen> observe = () -> Seen.now(impl);

            List<Future<Seen>> all = impl.callWith(ACME, () -> executor.invokeAll(List.of(observe, observe, observe)));
            Seen any = impl.callWith(GLOBEX, () -> executor.invokeAny(List.of(observe, observe)));

            assertThat(all).hasSize(3);
            for (Future<Seen> task : all) {
                assertThat(task.get(BOUND, TimeUnit.SECONDS).context()).containsSame(ACME);
            }
            assertThat(any.context()).containsSame(GLOBEX);
        }
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (3) a task submitted without a context sees none, never the previous task's")
    void taskSubmittedWithoutAContextSeesNone(Implementation impl) throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor(daemons())) {
            ContextualExecutor executor = impl.over(pool);
            Callable<Seen> observe = () -> Seen.now(impl);

            Seen acmeTask = impl.callWith(ACME, () -> executor.submit(observe)).get(BOUND, TimeUnit.SECONDS);
            Seen undecorated = pool.submit(observe).get(BOUND, TimeUnit.SECONDS); // straight to the delegate
            Seen contextless = executor.submit(observe).get(BOUND, TimeUnit.SECONDS);

            assertThat(acmeTask.context()).containsSame(ACME);
            assertThat(contextless.context()).isEmpty();
            assertThat(undecorated.context()).isEmpty();
            assertThat(List.of(contextless.thread(), undecorated.thread())).containsOnly(acmeTask.thread());
        }
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (5) a failing task's exception reaches Future.get as the cause, and the worker is left"
            + " clean")
    void failureReachesTheCallerUnchanged(Implementation impl) throws Exception {
        IOException failure = new IOException("export store unreachable");
        try (ExecutorService pool = Executors.newSingleThreadExecutor(daemons())) {
            ContextualExecutor executor = impl.over(pool);
            Future<String> failed = impl.callWith(
                    ACME,
                    () -> executor.submit(() -> {
                        throw failure;
                    }));

            assertThatThrownBy(() -> failed.get(BOUND, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isSameAs(failure);
            assertThat(pool.submit(() -> Seen.now(impl))
                            .get(BOUND, TimeUnit.SECONDS)
                            .context())
                    .as("the worker, seen by an undecorated task")
                    .isEmpty();
        }
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (5) an exception thrown by an executed Runnable reaches the worker's uncaught-exception"
            + " handler unchanged")
    void executedTaskFailureReachesTheUncaughtHandler(Implementation impl) throws Exception {
        IllegalStateException failure = new IllegalStateException("listener failed");
        CompletableFuture<Throwable> uncaught = new CompletableFuture<>();
        ThreadFactory reporting = Thread.ofPlatform()
                .daemon(true)
                .uncaughtExceptionHandler((thread, error) -> uncaught.complete(error))
                .factory();
        try (ExecutorService pool = Executors.newSingleThreadExecutor(reporting)) {
            ContextualExecutor executor = impl.over(pool);

            impl.runWith(
                    ACME,
                    () -> executor.execute(() -> {
                        throw failure;
                    }));

            assertThat(uncaught.get(BOUND, TimeUnit.SECONDS)).isSameAs(failure);
        }
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (5) cancel(true) interrupts the running task, which still sees its context while it"
            + " handles the interrupt")
    void cancellationInterruptsTheRunningTask(Implementation impl) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        CompletableFuture<Optional<RequestContext>> seenWhenInterrupted = new CompletableFuture<>();
        try (ExecutorService pool = Executors.newSingleThreadExecutor(daemons())) {
            ContextualExecutor executor = impl.over(pool);
            Future<?> running = impl.callWith(
                    ACME,
                    () -> executor.submit(() -> {
                        entered.countDown();
                        try {
                            never.await();
                        } catch (InterruptedException e) {
                            seenWhenInterrupted.complete(impl.current().get());
                            Thread.currentThread().interrupt(); // restore the status for whoever runs this thread next
                        }
                    }));
            assertThat(entered.await(BOUND, TimeUnit.SECONDS)).isTrue();

            assertThat(running.cancel(true)).isTrue();

            assertThat(seenWhenInterrupted.get(BOUND, TimeUnit.SECONDS)).containsSame(ACME);
            assertThat(pool.submit(() -> Seen.now(impl))
                            .get(BOUND, TimeUnit.SECONDS)
                            .context())
                    .as("the worker, seen by an undecorated task")
                    .isEmpty();
        }
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (5) shutdownNow interrupts the running task and returns the queued tasks as the"
            + " delegate holds them")
    void shutdownNowInterruptsAndReturnsTheQueuedWrappers(Implementation impl) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        CompletableFuture<Boolean> interrupted = new CompletableFuture<>();
        ExecutorService pool = Executors.newSingleThreadExecutor(daemons());
        ContextualExecutor executor = impl.over(pool);
        impl.runWith(ACME, () -> {
            executor.submit(() -> {
                entered.countDown();
                try {
                    never.await();
                    interrupted.complete(false);
                } catch (InterruptedException e) {
                    interrupted.complete(true);
                }
            });
            executor.submit(() -> "queued behind the first task");
        });
        assertThat(entered.await(BOUND, TimeUnit.SECONDS)).isTrue();

        List<Runnable> neverStarted = executor.shutdownNow();

        assertThat(interrupted.get(BOUND, TimeUnit.SECONDS)).isTrue();
        assertThat(neverStarted).singleElement().isNotInstanceOf(Future.class); // the wrapper, not the FutureTask
        assertThat(executor.awaitTermination(BOUND, TimeUnit.SECONDS)).isTrue();
        assertThat(executor.isShutdown()).isTrue();
        assertThat(executor.isTerminated()).isTrue();
    }

    private static int submitAndCountMismatches(
            Implementation impl, ExecutorService executor, CyclicBarrier start, RequestContext expected, int tasks)
            throws Exception {
        start.await(BOUND, TimeUnit.SECONDS); // every submitter submits at once, interleaving on the 4 workers
        List<Future<Optional<RequestContext>>> futures = new ArrayList<>();
        for (int i = 0; i < tasks; i++) {
            futures.add(executor.submit(() -> impl.current().get()));
        }
        int mismatches = 0;
        for (Future<Optional<RequestContext>> future : futures) {
            Optional<RequestContext> seen = future.get(BOUND, TimeUnit.SECONDS);
            mismatches += seen.filter(context -> context == expected).isPresent() ? 0 : 1;
        }
        return mismatches;
    }

    private static ThreadFactory daemons() {
        return Thread.ofPlatform().name("ex4-worker-", 0).daemon(true).factory();
    }

    // What one task observed: the context it found and the thread it ran on.
    private record Seen(Optional<RequestContext> context, Thread thread) {

        static Seen now(Implementation impl) {
            return new Seen(impl.current().get(), Thread.currentThread());
        }
    }
}
