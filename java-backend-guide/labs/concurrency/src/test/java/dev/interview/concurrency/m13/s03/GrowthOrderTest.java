package dev.interview.concurrency.m13.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Every task blocks on one release latch until the test has read the counts, so each count below is fixed: nothing in
// the pool can move between two readings (M13 plan §1, R1).
class GrowthOrderTest {

    @Test
    @DisplayName(
            "M13 §3 · with a bounded queue the pool starts core threads, then queues, then grows to max, then rejects")
    void coreThenQueueThenMaxThenReject() throws Exception {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2, 4, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(2), new RecordingThreadFactory("bounded"));
        CountDownLatch release = new CountDownLatch(1);
        try {
            List<BlockingTask> tasks = new ArrayList<>();
            List<String> readings = new ArrayList<>();
            for (int i = 1; i <= 6; i++) {
                BlockingTask task = new BlockingTask(release);
                tasks.add(task);
                pool.execute(task);
                readings.add("task " + i + ": threads=" + pool.getPoolSize() + " queued="
                        + pool.getQueue().size());
            }

            assertThat(readings)
                    .containsExactly(
                            "task 1: threads=1 queued=0", // below core: a new thread, with this task as its first
                            "task 2: threads=2 queued=0",
                            "task 3: threads=2 queued=1", // core reached: queue before growing
                            "task 4: threads=2 queued=2",
                            "task 5: threads=3 queued=2", // queue full: a thread beyond core, up to max
                            "task 6: threads=4 queued=2");
            assertThatThrownBy(() -> pool.execute(new BlockingTask(release)))
                    .isInstanceOf(RejectedExecutionException.class); // queue full and max reached: AbortPolicy
            // Task 5 runs before tasks 3 and 4, which were submitted earlier: a new thread starts with the task that
            // made it necessary, while the queued tasks wait for a free thread.
            tasks.get(4).awaitStarted();
            tasks.get(5).awaitStarted();
            assertThat(tasks.get(2).hasStarted()).isFalse();
            assertThat(tasks.get(3).hasStarted()).isFalse();
            assertThat(PoolSnapshot.of(pool).largestPoolSize()).isEqualTo(4);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §3 · with an unbounded queue the pool never grows past core")
    void unboundedQueueNeverGrowsPastCore() throws Exception {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2, 50, 60, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), new RecordingThreadFactory("unbounded"));
        CountDownLatch release = new CountDownLatch(1);
        try {
            for (int i = 0; i < 100; i++) {
                pool.execute(new BlockingTask(release));
            }

            assertThat(pool.getPoolSize()).isEqualTo(2); // the maximum of 50 is never used
            assertThat(pool.getLargestPoolSize()).isEqualTo(2);
            assertThat(pool.getQueue().size()).isEqualTo(98);
            assertThat(pool.getQueue().remainingCapacity()).isEqualTo(Integer.MAX_VALUE - 98);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §3 · with core 0 and a queue, the re-check after enqueueing starts exactly one thread")
    void coreZeroRunsOneThread() throws Exception {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                0, 10, 60, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), new RecordingThreadFactory("core-zero"));
        CountDownLatch release = new CountDownLatch(1);
        try {
            BlockingTask first = new BlockingTask(release);
            pool.execute(first);
            pool.execute(new BlockingTask(release));
            pool.execute(new BlockingTask(release));

            first.awaitStarted(); // queued, then picked up by the one thread the re-check started
            assertThat(pool.getPoolSize()).isEqualTo(1);
            assertThat(pool.getQueue().size()).isEqualTo(2);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §3 · with a SynchronousQueue every task beyond the idle threads starts a new thread")
    void synchronousQueueStartsAThreadPerBusyTask() throws Exception {
        RecordingThreadFactory threads = new RecordingThreadFactory("handoff");
        // The configuration of Executors.newCachedThreadPool, with a recording factory.
        ThreadPoolExecutor pool =
                new ThreadPoolExecutor(0, Integer.MAX_VALUE, 60, TimeUnit.SECONDS, new SynchronousQueue<>(), threads);
        CountDownLatch firstRelease = new CountDownLatch(1);
        CountDownLatch secondRelease = new CountDownLatch(1);
        try {
            for (int i = 0; i < 5; i++) {
                pool.execute(new BlockingTask(firstRelease));
            }
            assertThat(pool.getPoolSize()).isEqualTo(5); // five busy tasks, five threads
            assertThat(pool.getQueue().size()).isZero(); // a SynchronousQueue never holds a task

            firstRelease.countDown();
            for (Thread worker : threads.created()) {
                awaitIdleInGetTask(worker);
            }
            for (int i = 0; i < 7; i++) {
                pool.execute(new BlockingTask(secondRelease));
            }

            assertThat(pool.getPoolSize()).isEqualTo(7); // five idle threads took a task each, two were started
            assertThat(threads.created()).hasSize(7);
        } finally {
            firstRelease.countDown();
            secondRelease.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    // A worker is idle once it is parked, with a timeout, inside ThreadPoolExecutor.getTask: the timed poll on the
    // queue. The stack is read first: no task is queued, so a worker seen in getTask cannot leave it, and a
    // TIMED_WAITING state read afterwards is that poll. The state alone is not enough, because a BlockingTask waiting
    // for its release is TIMED_WAITING too.
    private static void awaitIdleInGetTask(Thread worker) {
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> {
            boolean inGetTask = Arrays.stream(worker.getStackTrace())
                    .anyMatch(frame -> frame.getMethodName().equals("getTask"));
            return inGetTask && worker.getState() == Thread.State.TIMED_WAITING;
        });
    }
}
