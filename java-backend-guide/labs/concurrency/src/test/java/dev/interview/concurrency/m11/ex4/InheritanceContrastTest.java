package dev.interview.concurrency.m11.ex4;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Exercise 11.4, criterion 4: the fix people try first, an InheritableThreadLocal, fails criterion 2 on a pool. The
// value is copied once, when the worker thread is created, from whichever thread caused the creation (M11 §11). Each
// test runs the same three submissions through ContextualExecutor as the control.
class InheritanceContrastTest {

    private static final long BOUND = 5;
    private static final RequestContext ACME = new RequestContext("acme", "alice");
    private static final RequestContext GLOBEX = new RequestContext("globex", "bob");

    // The rejected design: request context in an InheritableThreadLocal, set and removed by the request boundary.
    private static final InheritableThreadLocal<RequestContext> INHERITED = new InheritableThreadLocal<>();

    @AfterEach
    void clearTheTestThread() {
        INHERITED.remove();
    }

    @Test
    @DisplayName("Ex11.4 · (4) InheritableThreadLocal: the pool worker keeps the context it copied when it was created")
    void inheritedContextIsFrozenAtThreadCreation() throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Callable<Optional<RequestContext>> observe = () -> Optional.ofNullable(INHERITED.get());

            INHERITED.set(ACME); // request 1; its submit makes the pool create its only worker, on this thread
            Optional<RequestContext> first = pool.submit(observe).get(BOUND, TimeUnit.SECONDS);
            INHERITED.set(GLOBEX); // request 2 on the same submitting thread
            Optional<RequestContext> second = pool.submit(observe).get(BOUND, TimeUnit.SECONDS);
            INHERITED.remove(); // a submission with no request at all
            Optional<RequestContext> third = pool.submit(observe).get(BOUND, TimeUnit.SECONDS);

            assertThat(first).containsSame(ACME);
            assertThat(second).as("criterion 2 fails: expected globex").containsSame(ACME);
            assertThat(third).as("criterion 3 fails: expected none").containsSame(ACME);
        }
        assertThat(sameStepsThroughContextualExecutor())
                .containsExactly(Optional.of(ACME), Optional.of(GLOBEX), Optional.empty());
    }

    @Test
    @DisplayName("Ex11.4 · (4) InheritableThreadLocal: a worker created before any request never sees a context")
    void workerCreatedWithoutAContextNeverGetsOne() throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Callable<Optional<RequestContext>> observe = () -> Optional.ofNullable(INHERITED.get());
            pool.submit(() -> "warm-up at startup").get(BOUND, TimeUnit.SECONDS); // the worker exists from now on

            INHERITED.set(ACME);
            Optional<RequestContext> duringRequest = pool.submit(observe).get(BOUND, TimeUnit.SECONDS);

            assertThat(duringRequest).as("criterion 2 fails: expected acme").isEmpty();
        }
    }

    // The control: the same three submissions, through the solution, on a fresh one-thread pool.
    private static List<Optional<RequestContext>> sameStepsThroughContextualExecutor() throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            ContextualExecutor executor = ContextualExecutor.propagatingRequestContext(pool);
            Callable<Optional<RequestContext>> observe = RequestContext::current;

            Optional<RequestContext> first = RequestContext.callWith(ACME, () -> executor.submit(observe))
                    .get(BOUND, TimeUnit.SECONDS);
            Optional<RequestContext> second = RequestContext.callWith(GLOBEX, () -> executor.submit(observe))
                    .get(BOUND, TimeUnit.SECONDS);
            Optional<RequestContext> third = executor.submit(observe).get(BOUND, TimeUnit.SECONDS);
            return List.of(first, second, third);
        }
    }
}
