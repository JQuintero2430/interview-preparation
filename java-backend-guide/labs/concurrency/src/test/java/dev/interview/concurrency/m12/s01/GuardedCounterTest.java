package dev.interview.concurrency.m12.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

// M12 §1: lock and unlock give mutual exclusion and visibility, like a monitor (invariant over repeated runs).
class GuardedCounterTest {

    @RepeatedTest(20)
    @DisplayName("M12 §1 · lock and unlock order writes like a monitor: four threads always count 40,000")
    void countsEveryAdd() throws InterruptedException {
        GuardedCounter counter = new GuardedCounter();
        AtomicBoolean readerSawDecrease = new AtomicBoolean();
        AtomicBoolean writersDone = new AtomicBoolean();
        Thread reader = Threads.startDaemon("reader", () -> {
            long last = 0;
            while (!writersDone.get()) {
                long now = counter.value();
                if (now < last || now > 40_000) {
                    readerSawDecrease.set(true);
                }
                last = now;
            }
        });

        Threads.runConcurrently(4, () -> {
            for (int i = 0; i < 5_000; i++) {
                counter.addTwice(1); // two adds per call, each re-entering the lock
            }
        });
        writersDone.set(true);
        Threads.joinAll(Threads.DEFAULT_BOUND, reader);

        assertThat(counter.value()).isEqualTo(40_000);
        assertThat(readerSawDecrease).isFalse(); // every read under the lock saw a value no older than the last
    }
}
