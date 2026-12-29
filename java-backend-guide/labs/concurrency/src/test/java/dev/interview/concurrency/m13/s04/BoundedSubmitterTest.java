package dev.interview.concurrency.m13.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class BoundedSubmitterTest {

    private static ExecutorService fixedDaemonPool(int threads) {
        return Executors.newFixedThreadPool(
                threads, Thread.ofPlatform().name("bounded-", 1).daemon().factory());
    }

    @Test
    @DisplayName("M13 §4 · a semaphore in front of the pool makes producers wait instead of failing")
    void producerWaits() throws Exception {
        ExecutorService pool = fixedDaemonPool(2);
        BoundedSubmitter submitter = new BoundedSubmitter(pool, 3);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch fourthRan = new CountDownLatch(1);
        AtomicReference<Throwable> producerFailure = new AtomicReference<>();
        try {
            for (int i = 0; i < 3; i++) {
                submitter.submit(new BlockingTask(release)); // two run, one waits in the pool's queue
            }
            assertThat(submitter.availablePermits()).isZero();
            Thread producer = Thread.ofPlatform().daemon().start(() -> {
                try {
                    submitter.submit(fourthRan::countDown);
                } catch (Throwable t) {
                    producerFailure.set(t);
                }
            });
            ThreadStates.awaitState(producer, Thread.State.WAITING); // parked in Semaphore.acquire, not failing
            assertThat(fourthRan.getCount()).isEqualTo(1);

            release.countDown(); // permits come back as the blocked tasks end; the producer goes on
            assertThat(fourthRan.await(10, TimeUnit.SECONDS)).isTrue();
            producer.join(Duration.ofSeconds(10));
            assertThat(producerFailure.get()).isNull();
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §4 · trySubmit gives up after its bound and the task never runs")
    void trySubmitSheds() throws Exception {
        ExecutorService pool = fixedDaemonPool(1);
        BoundedSubmitter submitter = new BoundedSubmitter(pool, 1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger ran = new AtomicInteger();
        try {
            submitter.submit(new BlockingTask(release));
            assertThat(submitter.trySubmit(ran::incrementAndGet, Duration.ofMillis(20)))
                    .isFalse();
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(ran).hasValue(0);
        assertThat(submitter.availablePermits()).isEqualTo(1);
    }

    @Test
    @DisplayName("M13 §4 · a permit comes back when the task throws and when the executor refuses the task")
    void permitsNeverLeak() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor(Thread.ofPlatform()
                .name("leak-check-", 1)
                .daemon()
                .uncaughtExceptionHandler((thread, error) -> {}) // the failure below is expected
                .factory());
        BoundedSubmitter submitter = new BoundedSubmitter(pool, 2);
        submitter.submit(() -> {
            throw new IllegalStateException("task failed");
        });
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> submitter.availablePermits() == 2);

        Pools.shutdownAndAwait(pool);
        assertThatThrownBy(() -> submitter.submit(() -> {})).isInstanceOf(RejectedExecutionException.class);
        assertThat(submitter.availablePermits()).isEqualTo(2);
    }

    @RepeatedTest(20)
    @DisplayName("M13 §4 · with maxInFlight equal to the queue capacity, concurrent producers never see a rejection")
    void neverRejectsWhenSizedToTheQueue() throws Exception {
        int maxInFlight = 4;
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2,
                2,
                0,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(maxInFlight),
                Thread.ofPlatform().name("sized-", 1).daemon().factory(),
                new ThreadPoolExecutor.AbortPolicy());
        BoundedSubmitter submitter = new BoundedSubmitter(pool, maxInFlight);
        AtomicInteger completed = new AtomicInteger();
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        List<Thread> producers = new ArrayList<>();
        try {
            for (int p = 0; p < 8; p++) {
                producers.add(Thread.ofPlatform().daemon().start(() -> {
                    try {
                        for (int i = 0; i < 50; i++) {
                            submitter.submit(completed::incrementAndGet);
                        }
                    } catch (Throwable t) {
                        failures.add(t);
                    }
                }));
            }
            for (Thread producer : producers) {
                assertThat(producer.join(Duration.ofSeconds(10))).isTrue();
            }
        } finally {
            Pools.shutdownAndAwait(pool);
        }
        assertThat(failures).isEmpty();
        assertThat(completed).hasValue(400);
        assertThat(submitter.availablePermits()).isEqualTo(maxInFlight);
    }
}
