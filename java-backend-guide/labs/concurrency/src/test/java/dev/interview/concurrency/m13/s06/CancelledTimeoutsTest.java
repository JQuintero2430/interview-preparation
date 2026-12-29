package dev.interview.concurrency.m13.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The Production scenario of M13 §6: a timeout per request, cancelled when the response arrives.
class CancelledTimeoutsTest {

    private static final ThreadFactory DAEMONS =
            Thread.ofPlatform().name("s06-timeouts-", 1).daemon().factory();
    private static final int REQUESTS = 10_000;

    record PendingRequest(String id, byte[] body) {

        void failWithTimeout() {
            throw new IllegalStateException("timed out: " + id);
        }
    }

    @Test
    @DisplayName(
            "M13 §6 · cancelled timeouts stay queued by default; each cancelled task has already dropped its request")
    void defaultPolicyKeepsCancelledTasksQueued() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        try {
            WeakReference<PendingRequest> last = serveRequests(scheduler);

            // 10,000 cancelled tasks wait in the queue for their 30 s to pass, and getQueue().size() counts them.
            assertThat(scheduler.getQueue()).hasSize(REQUESTS);
            assertThat(scheduler.getQueue()).allMatch(task -> ((Future<?>) task).isCancelled());
            // FutureTask clears its callable when it completes or is cancelled, so the request itself is collectable:
            // what the queue retains is the task objects.
            awaitCleared(last);
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }

    @Test
    @DisplayName("M13 §6 · Schedulers.create removes a timeout from the queue as soon as it is cancelled")
    void removeOnCancelEmptiesTheQueue() throws Exception {
        ScheduledThreadPoolExecutor scheduler = Schedulers.create(1, DAEMONS);
        try {
            serveRequests(scheduler);

            assertThat(scheduler.getQueue()).isEmpty();
        } finally {
            Pools.shutdownAndAwait(scheduler); // returns at once: no pending timeout keeps the pool alive
        }
    }

    @Test
    @DisplayName("M13 §6 · Schedulers.create names its threads and drops pending one-shot tasks at shutdown")
    void schedulersPolicies() throws Exception {
        ScheduledThreadPoolExecutor scheduler = Schedulers.create("timeouts", 1);
        try {
            assertThat(scheduler.getRemoveOnCancelPolicy()).isTrue();
            assertThat(scheduler.getExecuteExistingDelayedTasksAfterShutdownPolicy())
                    .isFalse();
            assertThat(scheduler.getContinueExistingPeriodicTasksAfterShutdownPolicy())
                    .isFalse();
            assertThat(scheduler
                            .schedule(() -> Thread.currentThread().getName(), 0, TimeUnit.MILLISECONDS)
                            .get(10, TimeUnit.SECONDS))
                    .isEqualTo("timeouts-1");
            ScheduledFuture<?> pending = scheduler.schedule(() -> {}, 30, TimeUnit.SECONDS);

            scheduler.shutdown();
            assertThat(pending.isCancelled()).isTrue();
            assertThat(scheduler.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }

    // Each request arms a 30 s timeout that captures it, and the response arrives at once, so every timeout is
    // cancelled. Returns a weak reference to the last request; the caller holds no strong one.
    private static WeakReference<PendingRequest> serveRequests(ScheduledThreadPoolExecutor scheduler) {
        WeakReference<PendingRequest> last = null;
        for (int i = 0; i < REQUESTS; i++) {
            PendingRequest request = new PendingRequest("req-" + i, new byte[256]);
            ScheduledFuture<?> timeout = scheduler.schedule(request::failWithTimeout, 30, TimeUnit.SECONDS);
            timeout.cancel(false); // the response arrived
            last = new WeakReference<>(request);
        }
        return last;
    }

    // At most 20 GC requests, each followed by a 50 ms wait (nothing is enqueued: the queue only bounds the wait).
    private static void awaitCleared(WeakReference<?> reference) throws InterruptedException {
        ReferenceQueue<Object> unused = new ReferenceQueue<>();
        for (int i = 0; i < 20 && !reference.refersTo(null); i++) {
            System.gc();
            unused.remove(50);
        }
        assertThat(reference.refersTo(null)).isTrue();
    }
}
