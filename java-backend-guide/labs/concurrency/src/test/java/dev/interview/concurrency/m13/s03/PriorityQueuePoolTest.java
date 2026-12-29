package dev.interview.concurrency.m13.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PriorityQueuePoolTest {

    // A task the queue can order: a lower number runs first.
    record Prioritized(int priority, List<Integer> ranOrder)
            implements Runnable, Callable<Integer>, Comparable<Prioritized> {

        @Override
        public void run() {
            ranOrder.add(priority);
        }

        @Override
        public Integer call() {
            run();
            return priority;
        }

        @Override
        public int compareTo(Prioritized other) {
            return Integer.compare(priority, other.priority);
        }
    }

    @Test
    @DisplayName("M13 §3 · a PriorityBlockingQueue runs executed tasks by priority, not by arrival")
    void executeRunsByPriority() throws Exception {
        ThreadPoolExecutor pool = priorityPool("prio");
        List<Integer> ranOrder = new CopyOnWriteArrayList<>();
        try {
            BlockingTask blocker = new BlockingTask(); // the first task goes to a new thread, never into the queue
            pool.execute(blocker);
            blocker.awaitStarted();
            pool.execute(new Prioritized(3, ranOrder));
            pool.execute(new Prioritized(1, ranOrder));
            pool.execute(new Prioritized(2, ranOrder));

            blocker.release();

            Awaitility.await().until(() -> ranOrder.size() == 3);
            assertThat(ranOrder).containsExactly(1, 2, 3);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName(
            "M13 §3 · submit to a PriorityBlockingQueue pool throws ClassCastException at the first task that is queued")
    void submitFailsOnceATaskIsQueued() throws Exception {
        ThreadPoolExecutor pool = priorityPool("prio-submit");
        List<Integer> ranOrder = new CopyOnWriteArrayList<>();
        try {
            BlockingTask blocker = new BlockingTask();
            pool.submit((Runnable) blocker); // accepted: a new thread takes it as its first task
            blocker.awaitStarted();

            // The queue now gets the FutureTask that submit wraps around the task, and FutureTask is not Comparable,
            // even when the task inside it is.
            assertThatThrownBy(() -> pool.submit((Callable<Integer>) new Prioritized(1, ranOrder)))
                    .isInstanceOf(ClassCastException.class)
                    .hasMessageContaining("java.util.concurrent.FutureTask")
                    .hasMessageContaining("java.lang.Comparable");
            assertThat(pool.getQueue()).isEmpty(); // the task was not accepted
            blocker.release();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    private static ThreadPoolExecutor priorityPool(String name) {
        return new ThreadPoolExecutor(
                1, 1, 60, TimeUnit.SECONDS, new PriorityBlockingQueue<>(), new RecordingThreadFactory(name));
    }
}
