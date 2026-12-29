package dev.interview.concurrency.m13.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PrestartTest {

    @Test
    @DisplayName("M13 §3 · prestartAllCoreThreads starts core threads before any task")
    void prestartStartsCoreThreads() throws Exception {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                3, 6, 60, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), new RecordingThreadFactory("warm"));
        try {
            assertThat(pool.getPoolSize()).isZero(); // threads start on demand by default

            assertThat(pool.prestartAllCoreThreads()).isEqualTo(3);

            assertThat(pool.getPoolSize()).isEqualTo(3);
            assertThat(pool.getCompletedTaskCount()).isZero();
            assertThat(pool.prestartAllCoreThreads()).isZero(); // already at core; never beyond it
            assertThat(pool.prestartCoreThread()).isFalse();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §3 · tasks already in the queue a pool is built with wait until a thread is started")
    void prefilledQueueNeedsAThread() throws Exception {
        CountDownLatch ran = new CountDownLatch(1);
        LinkedBlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
        queue.add(ran::countDown);
        ThreadPoolExecutor pool =
                new ThreadPoolExecutor(1, 1, 60, TimeUnit.SECONDS, queue, new RecordingThreadFactory("prefilled"));
        try {
            assertThat(pool.getPoolSize()).isZero(); // no thread exists, so the queued task cannot have run
            assertThat(ran.getCount()).isEqualTo(1);

            assertThat(pool.prestartCoreThread()).isTrue();

            assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }
}
