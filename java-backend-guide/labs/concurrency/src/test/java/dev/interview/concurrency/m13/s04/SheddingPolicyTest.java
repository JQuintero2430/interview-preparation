package dev.interview.concurrency.m13.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SheddingPolicyTest {

    @Test
    @DisplayName("M13 §4 · SheddingPolicy counts every dropped task and never runs it on the caller")
    void countsAndDrops() throws InterruptedException {
        SheddingPolicy policy = new SheddingPolicy();
        ThreadPoolExecutor pool = SmallPools.oneThread(1, policy);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger ran = new AtomicInteger();
        try {
            SmallPools.saturate(pool, release);
            for (int i = 0; i < 3; i++) {
                pool.execute(ran::incrementAndGet);
            }
            assertThat(policy.shedCount()).isEqualTo(3);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(ran).hasValue(0);
    }

    @Test
    @DisplayName("M13 §4 · SheddingPolicy cancels a dropped submitted task so its caller does not wait forever")
    void cancelsSubmitted() throws InterruptedException {
        SheddingPolicy policy = new SheddingPolicy();
        ThreadPoolExecutor pool = SmallPools.oneThread(1, policy);
        CountDownLatch release = new CountDownLatch(1);
        try {
            SmallPools.saturate(pool, release);
            Future<String> future = pool.submit(() -> "audit written");
            assertThat(future.isCancelled()).isTrue();
            assertThatThrownBy(future::get).isInstanceOf(CancellationException.class); // returns at once
            assertThat(policy.shedCount()).isEqualTo(1);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }
}
