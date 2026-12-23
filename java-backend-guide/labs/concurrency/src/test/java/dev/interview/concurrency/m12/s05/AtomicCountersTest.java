package dev.interview.concurrency.m12.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

// M12 §5: invariants of correct atomic code under contention (STYLE-GUIDE §7.5). The tests never assert that a CAS
// failed or that a function was retried: that depends on the scheduling of one run.
class AtomicCountersTest {

    private static final int THREADS = 4;
    private static final int PER_THREAD = 25_000;

    @RepeatedTest(20)
    @DisplayName("M12 §5 · incrementAndGet from 4 threads always counts every increment")
    void incrementAndGetCountsEverything() throws InterruptedException {
        AtomicInteger counter = new AtomicInteger();

        Threads.runConcurrently(THREADS, () -> {
            for (int i = 0; i < PER_THREAD; i++) {
                counter.incrementAndGet();
            }
        });

        assertThat(counter.get()).isEqualTo(THREADS * PER_THREAD);
    }

    @RepeatedTest(20)
    @DisplayName("M12 §5 · updateAndGet may call its function more than once per successful update")
    void updateAndGetMayReapplyTheFunction() throws InterruptedException {
        int updatesPerThread = 1_000;
        AtomicInteger value = new AtomicInteger();
        AtomicLong functionCalls = new AtomicLong();

        Threads.runConcurrently(THREADS, () -> {
            for (int i = 0; i < updatesPerThread; i++) {
                value.updateAndGet(current -> {
                    functionCalls.incrementAndGet(); // a side effect: exactly what the Javadoc warns against
                    return current + 1;
                });
            }
        });

        int updates = THREADS * updatesPerThread;
        assertThat(value.get()).isEqualTo(updates); // every update lands exactly once
        assertThat(functionCalls.get()).isGreaterThanOrEqualTo(updates); // the function ran at least that often
    }
}
