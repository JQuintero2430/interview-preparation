package dev.interview.concurrency.m12.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

class PendingWritesTest {

    @RepeatedTest(20)
    @DisplayName("M12 §9 · a flusher draining while producers add hands over every record exactly once")
    void flusherGetsEveryRecordOnce() throws InterruptedException {
        PendingWrites pending = new PendingWrites();
        List<String> flushed = new ArrayList<>(); // touched only by the flusher thread, read after join
        AtomicBoolean producersDone = new AtomicBoolean();
        Thread flusher = Threads.startDaemon("flusher", () -> {
            while (!producersDone.get()) {
                pending.drainTo(flushed::add);
                Thread.onSpinWait();
            }
            pending.drainTo(flushed::add); // whatever was added before the flag was set
        });
        AtomicInteger producer = new AtomicInteger();

        Threads.runConcurrently(4, () -> {
            int p = producer.getAndIncrement();
            for (int i = 0; i < 5_000; i++) {
                pending.add("p" + p + "-" + i);
            }
        });
        producersDone.set(true);
        Threads.joinAll(Threads.DEFAULT_BOUND, flusher);

        assertThat(flushed).hasSize(20_000).doesNotHaveDuplicates();
        assertThat(pending.isIdle()).isTrue();
    }
}
