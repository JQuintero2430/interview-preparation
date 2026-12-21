package dev.interview.concurrency.m11.ex4;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Exercise 11.4, criterion 6: the premises of the written answer about virtual threads and scoped values. A virtual
// thread per task cannot carry a leftover, but it does not get the submitter's context either; a ScopedValue binding
// is not seen by a pool thread either. Both still need the capture at submission that ContextualExecutor does.
class VirtualThreadsAndScopedValuesTest {

    private static final long BOUND = 5;
    private static final RequestContext ACME = new RequestContext("acme", "alice");
    private static final RequestContext GLOBEX = new RequestContext("globex", "bob");

    @Test
    @DisplayName("Ex11.4 · (6) a virtual thread per task starts with no ThreadLocal context; the decorator brings the"
            + " submitter's")
    void virtualThreadsNeedTheCaptureToo() throws Exception {
        try (ExecutorService perTask = Executors.newVirtualThreadPerTaskExecutor()) {
            ContextualExecutor decorated = ContextualExecutor.propagatingRequestContext(perTask);

            Future<Optional<RequestContext>> plain =
                    RequestContext.callWith(ACME, () -> perTask.submit(RequestContext::current));
            Future<Optional<RequestContext>> captured =
                    RequestContext.callWith(ACME, () -> decorated.submit(RequestContext::current));
            Thread firstThread = perTask.submit(Thread::currentThread).get(BOUND, TimeUnit.SECONDS);
            Thread secondThread = perTask.submit(Thread::currentThread).get(BOUND, TimeUnit.SECONDS);

            assertThat(plain.get(BOUND, TimeUnit.SECONDS)).isEmpty();
            assertThat(captured.get(BOUND, TimeUnit.SECONDS)).containsSame(ACME);
            assertThat(firstThread.isVirtual()).isTrue();
            assertThat(secondThread).isNotSameAs(firstThread); // a new thread for every task: nothing to leak into
        }
    }

    @Test
    @DisplayName("Ex11.4 · (6) with a new thread per task, an InheritableThreadLocal is copied at submission")
    void threadPerTaskCopiesInheritableValuesAtSubmission() throws Exception {
        InheritableThreadLocal<RequestContext> inherited = new InheritableThreadLocal<>();
        try (ExecutorService perTask = Executors.newVirtualThreadPerTaskExecutor()) {
            inherited.set(ACME);
            Future<RequestContext> first = perTask.submit(inherited::get);
            inherited.set(GLOBEX);
            Future<RequestContext> second = perTask.submit(inherited::get);

            assertThat(first.get(BOUND, TimeUnit.SECONDS)).isSameAs(ACME);
            assertThat(second.get(BOUND, TimeUnit.SECONDS)).isSameAs(GLOBEX); // the thread was created by submit
        } finally {
            inherited.remove();
        }
    }

    @Test
    @DisplayName("Ex11.4 · (6) a ScopedValue binding ends with the call and is not seen by a task on a pool thread")
    void scopedValueIsNotInheritedByAPool() throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Optional<RequestContext>> fromPool =
                    ScopedRequestContext.callWith(ACME, () -> pool.submit(ScopedRequestContext::current));

            assertThat(fromPool.get(BOUND, TimeUnit.SECONDS)).isEmpty();
            assertThat(ScopedRequestContext.current()).isEmpty(); // the binding ended when callWith returned
        }
    }
}
