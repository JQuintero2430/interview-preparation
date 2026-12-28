package dev.interview.concurrency.m13.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

class ExecutionOrderAndVisibilityTest {

    private static final int TASKS = 200;

    @RepeatedTest(20)
    @DisplayName("M13 §1 · a single-thread executor runs tasks one at a time, in submission order")
    void singleThreadExecutorIsSequential() throws Exception {
        List<Integer> order = new ArrayList<>(); // plain list: only the one worker touches it
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> last = null;
            for (int i = 0; i < TASKS; i++) {
                int task = i;
                last = pool.submit(() -> {
                    maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
                    order.add(task);
                    running.decrementAndGet();
                });
            }
            last.get(10, TimeUnit.SECONDS); // the tasks' writes happen-before get returns

            assertThat(order)
                    .containsExactlyElementsOf(IntStream.range(0, TASKS).boxed().toList());
            assertThat(maxRunning.get()).isEqualTo(1);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(20)
    @DisplayName(
            "M13 §1 · writes before submit are visible to the task, and the task's writes are visible after get returns")
    void submitAndGetPublishPlainFields() throws Exception {
        PlainBox box = new PlainBox();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            box.input = 41; // plain write before submit
            Future<?> done = pool.submit(() -> {
                box.output = box.input + 1; // plain read and write in the worker
            });
            done.get(10, TimeUnit.SECONDS);

            assertThat(box.output).isEqualTo(42); // plain read after get
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    private static final class PlainBox {
        int input;
        int output;
    }
}
