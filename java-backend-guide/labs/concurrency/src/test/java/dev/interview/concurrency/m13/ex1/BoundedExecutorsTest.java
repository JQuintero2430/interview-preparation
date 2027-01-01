package dev.interview.concurrency.m13.ex1;

import static dev.interview.concurrency.m13.ex1.OverflowStrategy.CALLER_RUNS;
import static dev.interview.concurrency.m13.ex1.OverflowStrategy.REJECT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import dev.interview.concurrency.m13.ex1.RecordingListener.Report;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

// Ex13.1: one test or more per acceptance criterion, named "Ex13.1 · (k) …". Counts are read while every task is
// blocked on a latch the test controls, or after the pool has terminated, so each asserted number is exact. Every
// pool is shut down in finally, and every wait has a bound.
class BoundedExecutorsTest {

    private static final Duration BOUND = Duration.ofSeconds(10);
    private static final Duration KEEP_ALIVE = Duration.ofSeconds(30);

    private final RecordingListener listener = new RecordingListener();

    @Test
    @DisplayName("Ex13.1 · (1) workers are named <name>-<n> and an execute()d failure reaches the listener with the"
            + " pool name and the worker")
    void workersAreNamedAndReportToTheListener() throws Exception {
        ManagedPool pool = create("orders", 2, 2, 2, REJECT);
        CountDownLatch release = new CountDownLatch(1);
        try {
            BlockingTask first = new BlockingTask(release);
            BlockingTask second = new BlockingTask(release);
            pool.submit(first);
            pool.submit(second);
            first.awaitStarted();
            second.awaitStarted();
            assertThat(List.of(first.threadName(), second.threadName()))
                    .containsExactlyInAnyOrder("orders-1", "orders-2");
            release.countDown();

            IllegalStateException boom = new IllegalStateException("boom");
            AtomicReference<Thread> ranOn = new AtomicReference<>();
            pool.execute(() -> {
                ranOn.set(Thread.currentThread());
                throw boom;
            });
            listener.awaitReports(1, BOUND);

            Report report = listener.reports().getFirst();
            assertThat(report.poolName()).isEqualTo("orders");
            assertThat(report.worker()).isSameAs(ranOn.get());
            assertThat(report.worker().getName()).matches("orders-[12]");
            assertThat(report.worker().isDaemon()).isFalse();
            assertThat(report.failure()).isSameAs(boom);
        } finally {
            release.countDown();
            closeAndAssertTerminated(pool);
        }
    }

    @RepeatedTest(20)
    @DisplayName(
            "Ex13.1 · (2) 32 concurrent submitters of blocked tasks: at most max threads, exactly the queue capacity"
                    + " queued, every other task rejected")
    void neverExceedsMaxThreadsOrQueueCapacity() throws Exception {
        ManagedPool pool = create("bounded", 2, 4, 4, REJECT);
        CountDownLatch release = new CountDownLatch(1);
        LongAdder refused = new LongAdder();
        try {
            Threads.runConcurrently(32, () -> executeOrCount(pool, new BlockingTask(release), refused));
            Awaitility.await().atMost(BOUND).until(() -> pool.snapshot().active() == 4);

            PoolStats stats = pool.snapshot();
            assertThat(stats.largestPoolSize()).isEqualTo(4); // the high-water mark: max was never exceeded
            assertThat(stats.poolSize()).isEqualTo(4);
            assertThat(stats.queued()).isEqualTo(4);
            assertThat(stats.submitted()).isEqualTo(32);
            assertThat(stats.rejected()).isEqualTo(24);
            assertThat(refused.sum()).isEqualTo(24); // each rejection reached its submitter as an exception
        } finally {
            release.countDown();
            closeAndAssertTerminated(pool);
        }
    }

    @Test
    @DisplayName("Ex13.1 · (3) REJECT throws PoolSaturatedException with the pool name and counts, and counts every"
            + " rejection")
    void rejectThrowsPoolSaturatedException() throws Exception {
        ManagedPool pool = create("reports", 1, 1, 1, REJECT);
        CountDownLatch release = new CountDownLatch(1);
        try {
            fill(pool, release);

            assertThatThrownBy(() -> pool.execute(() -> {}))
                    .isInstanceOf(RejectedExecutionException.class)
                    .hasMessage("pool reports is saturated: 1 of 1 threads, 1 queued; rejection 1")
                    .isInstanceOfSatisfying(PoolSaturatedException.class, saturated -> {
                        assertThat(saturated.poolName()).isEqualTo("reports");
                        assertThat(saturated.poolSize()).isEqualTo(1);
                        assertThat(saturated.queued()).isEqualTo(1);
                        assertThat(saturated.rejection()).isEqualTo(1);
                    });
            assertThatThrownBy(() -> pool.submit(() -> "late"))
                    .isInstanceOfSatisfying(
                            PoolSaturatedException.class,
                            saturated -> assertThat(saturated.rejection()).isEqualTo(2));
            assertThat(pool.snapshot().rejected()).isEqualTo(2);
        } finally {
            release.countDown();
            closeAndAssertTerminated(pool);
        }
    }

    @Test
    @DisplayName("Ex13.1 · (3) CALLER_RUNS runs the overflowing task on the submitting thread, before execute returns,"
            + " and counts it")
    void callerRunsOnTheSubmitter() throws Exception {
        ManagedPool pool = create("audit", 1, 1, 1, CALLER_RUNS);
        CountDownLatch release = new CountDownLatch(1);
        try {
            fill(pool, release);

            AtomicReference<Thread> ranOn = new AtomicReference<>();
            pool.execute(() -> ranOn.set(Thread.currentThread()));
            Future<String> submitted = pool.submit(() -> Thread.currentThread().getName());

            assertThat(ranOn.get()).isSameAs(Thread.currentThread());
            assertThat(submitted.isDone()).isTrue(); // it ran inside submit(), on this thread
            assertThat(submitted.resultNow()).isEqualTo(Thread.currentThread().getName());
            assertThat(pool.snapshot().rejected()).isEqualTo(2);
        } finally {
            release.countDown();
            closeAndAssertTerminated(pool);
        }
    }

    @ParameterizedTest
    @EnumSource(OverflowStrategy.class)
    @DisplayName("Ex13.1 · (3) after shutdown both strategies refuse with a plain RejectedExecutionException, the task"
            + " never runs, and the refusal is counted")
    void shutDownPoolRefusesUnderEveryStrategy(OverflowStrategy strategy) {
        ManagedPool pool = create("closed", 1, 1, 1, strategy);
        assertThat(pool.shutdownGracefully(BOUND).finishedInTime()).isTrue();
        AtomicBoolean ran = new AtomicBoolean();

        assertThatThrownBy(() -> pool.execute(() -> ran.set(true)))
                .isExactlyInstanceOf(RejectedExecutionException.class)
                .hasMessage("pool closed is shut down");
        assertThat(ran).isFalse();
        assertThat(pool.snapshot().rejected()).isEqualTo(1);
        assertThat(pool.snapshot().submitted()).isEqualTo(1);
    }

    @RepeatedTest(20)
    @DisplayName("Ex13.1 · (4) a task that throws from execute is reported once and its worker is replaced: the pool"
            + " keeps its size and the next worker is <name>-3")
    void failingTaskIsReportedOnceAndItsWorkerReplaced() throws Exception {
        ManagedPool pool = create("jobs", 2, 2, 4, REJECT);
        CountDownLatch release = new CountDownLatch(1);
        try {
            pool.submit(() -> "warm-up").get(BOUND.toNanos(), TimeUnit.NANOSECONDS); // starts jobs-1
            pool.submit(() -> "warm-up").get(BOUND.toNanos(), TimeUnit.NANOSECONDS); // below core: starts jobs-2
            IllegalStateException boom = new IllegalStateException("boom");
            AtomicReference<Thread> failedOn = new AtomicReference<>();

            pool.execute(() -> {
                failedOn.set(Thread.currentThread());
                throw boom;
            });
            listener.awaitReports(1, BOUND);
            // processWorkerExit starts the replacement before the dying thread's handler runs
            assertThat(pool.snapshot().poolSize()).isEqualTo(2);
            Thread dead = failedOn.get();
            Awaitility.await().atMost(BOUND).until(() -> !dead.isAlive());

            BlockingTask one = new BlockingTask(release);
            BlockingTask two = new BlockingTask(release);
            pool.execute(one);
            pool.execute(two);
            one.awaitStarted();
            two.awaitStarted();
            String survivor = dead.getName().equals("jobs-1") ? "jobs-2" : "jobs-1";
            assertThat(List.of(one.threadName(), two.threadName())).containsExactlyInAnyOrder(survivor, "jobs-3");
        } finally {
            release.countDown();
            closeAndAssertTerminated(pool);
        }
        assertThat(listener.reports()).hasSize(1); // once, even after the pool has terminated
        assertThat(listener.reports().getFirst().failure()).hasMessage("boom");
    }

    @Test
    @DisplayName("Ex13.1 · (5) active + queued + completed + rejected equals the submissions, with tasks blocked and"
            + " after termination; a failed task counts as completed")
    void countsAddUpToTheSubmissions() throws Exception {
        ManagedPool pool = create("ledger", 1, 1, 1, CALLER_RUNS);
        CountDownLatch release = new CountDownLatch(1);
        fill(pool, release);
        pool.execute(() -> {}); // full: runs on this thread, counted as rejected
        pool.submit(() -> "also on this thread");

        PoolStats blocked = pool.snapshot();
        assertThat(List.of(blocked.active(), blocked.queued())).containsExactly(1, 1);
        assertThat(List.of(blocked.completed(), blocked.rejected(), blocked.submitted()))
                .containsExactly(0L, 2L, 4L);
        assertThat(blocked.accountedFor()).isEqualTo(blocked.submitted());

        release.countDown();
        Awaitility.await().atMost(BOUND).until(() -> pool.snapshot().completed() == 2);
        pool.execute(() -> {
            throw new IllegalStateException("still completed");
        });
        listener.awaitReports(1, BOUND);
        assertThat(pool.shutdownGracefully(BOUND).finishedInTime()).isTrue();

        PoolStats end = pool.snapshot();
        assertThat(List.of(end.active(), end.queued())).containsExactly(0, 0);
        assertThat(List.of(end.completed(), end.rejected(), end.submitted())).containsExactly(3L, 2L, 5L);
        assertThat(end.accountedFor()).isEqualTo(end.submitted());
    }

    @RepeatedTest(20)
    @DisplayName("Ex13.1 · (5) 8 threads submitting 400 short tasks: after termination completed equals the tasks that"
            + " ran, rejected equals the exceptions the submitters saw, and together they equal the submissions")
    void countsAddUpUnderConcurrentSubmitters() throws Exception {
        ManagedPool pool = create("burst", 2, 4, 8, REJECT);
        LongAdder ran = new LongAdder();
        LongAdder refused = new LongAdder();
        try {
            Threads.runConcurrently(8, () -> {
                for (int i = 0; i < 50; i++) {
                    executeOrCount(pool, ran::increment, refused);
                }
            });
        } finally {
            closeAndAssertTerminated(pool);
        }

        PoolStats end = pool.snapshot();
        assertThat(end.submitted()).isEqualTo(400);
        assertThat(end.completed()).isEqualTo(ran.sum());
        assertThat(end.rejected()).isEqualTo(refused.sum());
        assertThat(end.accountedFor()).isEqualTo(400);
        assertThat(end.largestPoolSize()).isLessThanOrEqualTo(4);
    }

    @Test
    @DisplayName("Ex13.1 · (6) shutdownGracefully returns finishedInTime when the running and queued work ends within"
            + " the grace period")
    void gracefulShutdownLetsQueuedWorkFinish() throws Exception {
        ManagedPool pool = create("graceful", 2, 2, 4, REJECT);
        CountDownLatch release = new CountDownLatch(1);
        List<Future<String>> futures = List.of(
                pool.submit(new BlockingTask(release)),
                pool.submit(new BlockingTask(release)),
                pool.submit(new BlockingTask(release)), // queued
                pool.submit(new BlockingTask(release))); // queued
        release.countDown();

        ShutdownOutcome outcome = pool.shutdownGracefully(BOUND);

        assertThat(outcome.finishedInTime()).isTrue();
        assertThat(outcome.terminated()).isTrue();
        assertThat(outcome.neverStarted()).isEmpty();
        assertThat(futures).allMatch(future -> future.state() == Future.State.SUCCESS);
        assertThat(pool.snapshot().completed()).isEqualTo(4);
    }

    @Test
    @DisplayName("Ex13.1 · (6) past the grace period it interrupts the running tasks, returns the never-started ones"
            + " with their Futures cancelled, and leaves no worker alive")
    void lateShutdownInterruptsAndReturnsTheNeverStarted() throws Exception {
        ManagedPool pool = create("ex1-drain", 2, 2, 3, REJECT);
        CountDownLatch never = new CountDownLatch(1);
        BlockingTask first = new BlockingTask(never);
        BlockingTask second = new BlockingTask(never);
        Future<String> running = pool.submit(first);
        pool.submit(second);
        first.awaitStarted();
        second.awaitStarted();
        List<Future<String>> queued = List.of(
                pool.submit(new BlockingTask(never)),
                pool.submit(new BlockingTask(never)),
                pool.submit(new BlockingTask(never)));

        long start = System.nanoTime();
        ShutdownOutcome outcome = pool.shutdownGracefully(Duration.ofMillis(100));
        Duration took = Duration.ofNanos(System.nanoTime() - start);

        assertThat(outcome.finishedInTime()).isFalse();
        assertThat(outcome.terminated()).isTrue();
        assertThat(List.<Object>copyOf(outcome.neverStarted())).containsExactlyElementsOf(queued); // same FutureTasks
        assertThat(queued).allMatch(Future::isCancelled);
        assertThat(first.wasInterrupted()).isTrue();
        assertThat(second.wasInterrupted()).isTrue();
        assertThat(running.state()).isEqualTo(Future.State.FAILED); // BlockingTask rethrows InterruptedException
        assertThat(took).isBetween(Duration.ofMillis(100), Duration.ofSeconds(5));
        Awaitility.await()
                .atMost(BOUND)
                .until(() -> liveThreadsNamed("ex1-drain-").isEmpty());
    }

    @Test
    @DisplayName("Ex13.1 · (6) a caller interrupted while waiting stops the pool at once, returns the never-started"
            + " tasks and keeps its interrupt status")
    void interruptedCallerStopsThePoolAndKeepsItsInterrupt() throws Exception {
        ManagedPool pool = create("interrupted", 1, 1, 1, REJECT);
        CountDownLatch never = new CountDownLatch(1);
        BlockingTask running = new BlockingTask(never);
        pool.submit(running);
        running.awaitStarted();
        Future<String> queued = pool.submit(new BlockingTask(never));

        Thread.currentThread().interrupt();
        ShutdownOutcome outcome = pool.shutdownGracefully(BOUND);
        boolean keptInterrupt = Thread.interrupted(); // reads and clears it, so the rest of the test can wait

        assertThat(keptInterrupt).isTrue();
        assertThat(outcome.finishedInTime()).isFalse();
        assertThat(outcome.neverStarted()).containsExactly((Runnable) queued);
        assertThat(queued.isCancelled()).isTrue();
        running.awaitInterrupted();
        closeAndAssertTerminated(pool);
    }

    private ManagedPool create(String name, int core, int max, int queue, OverflowStrategy overflow) {
        return BoundedExecutors.create(new PoolSpec(name, core, max, queue, KEEP_ALIVE, overflow), listener);
    }

    // One task running and one queued, both blocked on release: a pool of 1 thread and a queue of 1 is then full.
    private static void fill(ManagedPool pool, CountDownLatch release) throws InterruptedException {
        BlockingTask running = new BlockingTask(release);
        pool.execute(running);
        running.awaitStarted();
        pool.execute(new BlockingTask(release));
    }

    private static void executeOrCount(ManagedPool pool, Runnable task, LongAdder refused) {
        try {
            pool.execute(task);
        } catch (PoolSaturatedException e) {
            refused.increment();
        }
    }

    private static void closeAndAssertTerminated(ManagedPool pool) {
        assertThat(pool.shutdownGracefully(BOUND).terminated())
                .as("pool %s terminated", pool.name())
                .isTrue();
    }

    private static List<Thread> liveThreadsNamed(String prefix) {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith(prefix))
                .toList();
    }
}
