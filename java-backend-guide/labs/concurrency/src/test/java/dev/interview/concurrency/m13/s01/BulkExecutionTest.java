package dev.interview.concurrency.m13.s01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BulkExecutionTest {

    @Test
    @DisplayName("M13 §1 · invokeAll returns futures in task order, all done, whatever order the tasks finish in")
    void invokeAllKeepsTaskOrder() throws Exception {
        CountDownLatch secondDone = new CountDownLatch(1);
        CountDownLatch thirdDone = new CountDownLatch(1);
        List<String> finished = new CopyOnWriteArrayList<>();
        List<Callable<String>> tasks = List.of(
                () -> {
                    secondDone.await(10, TimeUnit.SECONDS);
                    finished.add("first");
                    return "first";
                },
                () -> {
                    thirdDone.await(10, TimeUnit.SECONDS);
                    finished.add("second");
                    secondDone.countDown();
                    throw new IllegalStateException("second failed");
                },
                () -> {
                    finished.add("third");
                    thirdDone.countDown();
                    return "third";
                });
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<String>> futures = pool.invokeAll(tasks);

            assertThat(finished).containsExactly("third", "second", "first");
            assertThat(futures).allMatch(Future::isDone);
            assertThat(futures.get(0).resultNow()).isEqualTo("first");
            assertThat(futures.get(1).state()).isEqualTo(Future.State.FAILED);
            assertThat(futures.get(1).exceptionNow()).hasMessage("second failed");
            assertThat(futures.get(2).resultNow()).isEqualTo("third");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §1 · invokeAny returns the first successful result and cancels the others, interrupting them")
    void invokeAnyCancelsTheLosers() throws Exception {
        BlockingTask slowA = new BlockingTask();
        BlockingTask slowB = new BlockingTask();
        Callable<String> fast = () -> {
            slowA.awaitStarted(); // both losers are running before the winner returns
            slowB.awaitStarted();
            return "fast";
        };
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            String result = pool.invokeAny(List.<Callable<String>>of(fast, slowA, slowB));

            assertThat(result).isEqualTo("fast");
            slowA.awaitInterrupted(); // cancel(true) interrupted the running losers
            slowB.awaitInterrupted();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §1 · invokeAny throws ExecutionException when every task fails")
    void invokeAnyFailsWhenAllFail() throws InterruptedException {
        Callable<String> failing = () -> {
            throw new IllegalStateException("no quote");
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            assertThatThrownBy(() -> pool.invokeAny(List.of(failing, failing)))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .hasMessage("no quote");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }
}
