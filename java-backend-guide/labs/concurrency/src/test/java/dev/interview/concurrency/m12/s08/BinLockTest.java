package dev.interview.concurrency.m12.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BinLockTest {

    private static final Duration QUICK = Duration.ofSeconds(5);

    // A, B share a bin (same hash); C is in another bin of the default 16-bin table.
    private final FixedHashKey a = new FixedHashKey("a", 7);
    private final FixedHashKey b = new FixedHashKey("b", 7);
    private final FixedHashKey c = new FixedHashKey("c", 8);

    private final ConcurrentHashMap<FixedHashKey, String> map = new ConcurrentHashMap<>();
    private final CountDownLatch insideCompute = new CountDownLatch(1);
    private final CountDownLatch finishCompute = new CountDownLatch(1);

    @Test
    @DisplayName("M12 §8 · a slow compute on one key does not block a get on the same key")
    void getDoesNotWaitForCompute() throws InterruptedException {
        map.put(a, "old");
        Thread computer = startSlowCompute();
        insideCompute.await();

        // get takes no lock: it returns the value of the last completed update while compute still runs.
        assertThat(assertTimeoutPreemptively(QUICK, () -> map.get(a))).isEqualTo("old");

        finishCompute.countDown();
        Threads.joinAll(QUICK, computer);
        assertThat(map.get(a)).isEqualTo("new");
    }

    @Test
    @DisplayName("M12 §8 · a slow compute blocks a put to the same bin, not a put to another bin")
    void computeBlocksItsBinOnly() throws InterruptedException {
        map.put(a, "old");
        Thread computer = startSlowCompute();
        insideCompute.await();

        Thread sameBin = Threads.startDaemon("put-same-bin", () -> map.put(b, "b"));
        ThreadStates.awaitState(sameBin, Thread.State.BLOCKED);
        ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(sameBin.threadId());
        // The monitor is the bin's first node, the one holding key a.
        assertThat(info.getLockName()).startsWith("java.util.concurrent.ConcurrentHashMap$Node@");
        assertThat(info.getLockOwnerName()).isEqualTo("slow-compute");

        // Another bin is not affected, and reads are never blocked, even for the waiting key.
        assertTimeoutPreemptively(QUICK, () -> map.put(c, "c"));
        assertThat(assertTimeoutPreemptively(QUICK, () -> map.get(b))).isNull();

        finishCompute.countDown();
        Threads.joinAll(QUICK, computer, sameBin);
        assertThat(map).containsEntry(a, "new").containsEntry(b, "b").containsEntry(c, "c");
    }

    private Thread startSlowCompute() {
        return Threads.startDaemon(
                "slow-compute",
                () -> map.compute(a, (key, old) -> {
                    insideCompute.countDown();
                    awaitQuietly(finishCompute);
                    return "new";
                }));
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
