package dev.interview.concurrency.m13.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Keep-alive claims are waited for with a bound (Awaitility), never with a fixed sleep (M13 plan §1).
class KeepAliveTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    @RepeatedTest(20)
    @DisplayName(
            "M13 §3 · an idle thread beyond core ends after keep-alive, and either thread may be the one that stays")
    void excessIdleThreadEnds() throws Exception {
        RecordingThreadFactory threads = new RecordingThreadFactory("elastic");
        ThreadPoolExecutor pool =
                new ThreadPoolExecutor(1, 2, 50, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1), threads);
        CountDownLatch release = new CountDownLatch(1);
        try {
            pool.execute(new BlockingTask(release)); // thread 1
            pool.execute(new BlockingTask(release)); // queued
            pool.execute(new BlockingTask(release)); // queue full: thread 2
            assertThat(pool.getPoolSize()).isEqualTo(2);

            release.countDown();
            Awaitility.await().atMost(BOUND).until(() -> pool.getCompletedTaskCount() == 3);
            Awaitility.await().atMost(BOUND).until(() -> pool.getPoolSize() == 1);

            // A worker carries no "core" mark: core is a count. Whichever worker times out first while the pool is
            // above core ends; the other one stays. The permitted set is either thread.
            Awaitility.await().atMost(BOUND).until(() -> liveThreads(threads).size() == 1);
            assertThat(liveThreads(threads)).singleElement().isIn("elastic-1", "elastic-2");
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §3 · allowCoreThreadTimeOut lets core threads end too, and a later task starts a new thread")
    void coreThreadsTimeOutWhenAllowed() throws Exception {
        RecordingThreadFactory threads = new RecordingThreadFactory("idle-core");
        ThreadPoolExecutor pool =
                new ThreadPoolExecutor(2, 2, 50, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), threads);
        pool.allowCoreThreadTimeOut(true);
        try {
            pool.execute(() -> {});
            pool.execute(() -> {});
            assertThat(pool.getPoolSize()).isEqualTo(2);

            Awaitility.await().atMost(BOUND).until(() -> pool.getPoolSize() == 0);

            CountDownLatch ran = new CountDownLatch(1);
            pool.execute(ran::countDown);
            assertThat(ran.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
            assertThat(threads.created()).hasSize(3); // the third thread is new: the old ones are gone
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §3 · allowCoreThreadTimeOut refuses a zero keep-alive")
    void coreTimeOutNeedsAKeepAlive() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), new RecordingThreadFactory("zero"));
        try {
            assertThatThrownBy(() -> pool.allowCoreThreadTimeOut(true))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Core threads must have nonzero keep alive times");
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<String> liveThreads(RecordingThreadFactory threads) {
        return threads.created().stream()
                .filter(Thread::isAlive)
                .map(Thread::getName)
                .toList();
    }
}
