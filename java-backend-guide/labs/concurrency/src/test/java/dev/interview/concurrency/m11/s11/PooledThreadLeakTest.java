package dev.interview.concurrency.m11.s11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M11 §11: a ThreadLocal value outlives the task that set it when the thread is pooled. A one-thread executor makes the
// reuse deterministic: both tasks run on the same worker, one after the other, so nothing here depends on scheduling.
class PooledThreadLeakTest {

    private static final long BOUND_SECONDS = 5;
    private static final ReportHandler REPORTS = new ReportHandler();

    @Test
    @DisplayName("M11 §11 · a value left on a single pooled thread is seen by the next task")
    void leakyFilter_nextTaskOnTheSameThreadSeesThePreviousTenant() throws Exception {
        RequestHandler chain = new LeakyTenantFilter(REPORTS);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            String first = run(pool, () -> chain.handle(new Request("acme", "/invoices")));
            // A task that does not go through the filter (a scheduled export, a health check) on the same thread:
            String second = run(pool, () -> REPORTS.handle(new Request("globex", "/export")));

            assertThat(first).isEqualTo("report /invoices for acme");
            assertThat(second).isEqualTo("report /export for acme"); // another tenant's id, left by the first task
        }
    }

    @Test
    @DisplayName("M11 §11 · remove() in finally prevents the leak")
    void tenantFilter_removesTheValueWhenTheRequestEnds() throws Exception {
        RequestHandler chain = new TenantFilter(REPORTS);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            String first = run(pool, () -> chain.handle(new Request("acme", "/invoices")));
            String second = run(pool, () -> REPORTS.handle(new Request("globex", "/export")));

            assertThat(first).isEqualTo("report /invoices for acme");
            assertThat(second).isEqualTo("report /export for <no tenant>");
        }
    }

    @Test
    @DisplayName("M11 §11 · remove() in finally prevents the leak when the handler throws")
    void tenantFilter_removesTheValueWhenTheHandlerThrows() throws Exception {
        RequestHandler failing = request -> {
            throw new IllegalStateException("report store down");
        };
        RequestHandler chain = new TenantFilter(failing);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            assertThatThrownBy(() -> run(pool, () -> chain.handle(new Request("acme", "/invoices"))))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(IllegalStateException.class);
            String next = run(pool, () -> REPORTS.handle(new Request("globex", "/export")));

            assertThat(next).isEqualTo("report /export for <no tenant>");
        }
    }

    private static String run(ExecutorService pool, Callable<String> task)
            throws InterruptedException, ExecutionException, TimeoutException {
        return pool.submit(task).get(BOUND_SECONDS, TimeUnit.SECONDS);
    }
}
