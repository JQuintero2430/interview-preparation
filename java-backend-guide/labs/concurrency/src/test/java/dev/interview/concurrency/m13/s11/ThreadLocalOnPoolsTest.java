package dev.interview.concurrency.m13.s11;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThreadLocalOnPoolsTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    @Test
    @DisplayName("M13 §11 · a ThreadLocal set on the caller is not visible to a pool task")
    void callerValueIsNotVisibleOnTheWorker() throws Exception {
        ThreadLocal<String> requestId = new ThreadLocal<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            requestId.set("req-42");

            Future<String> seen = pool.submit(requestId::get);

            assertThat(seen.get(BOUND.toSeconds(), TimeUnit.SECONDS)).isNull();
            assertThat(requestId.get()).isEqualTo("req-42");
        } finally {
            requestId.remove();
            Pools.shutdownAndAwait(pool, BOUND);
        }
    }
}
