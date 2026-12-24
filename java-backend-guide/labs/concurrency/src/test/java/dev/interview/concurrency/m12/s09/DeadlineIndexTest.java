package dev.interview.concurrency.m12.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class DeadlineIndexTest {

    private final DeadlineIndex index = new DeadlineIndex();

    @Test
    @DisplayName("M12 §9 · pollExpired returns the due sessions earliest first and keeps the rest")
    void pollsDueEntriesInOrder() {
        index.track("s-late", 300);
        index.track("s-b", 100);
        index.track("s-a", 100);
        index.track("s-early", 50);

        assertThat(index.pollExpired(100)).containsExactly("s-early", "s-a", "s-b");
        assertThat(index.pollExpired(100)).isEmpty();
        assertThat(index.trackedCount()).isEqualTo(1);
        assertThat(index.pollExpired(300)).containsExactly("s-late");
    }

    @RepeatedTest(20)
    @DisplayName("M12 §9 · concurrent sweepers claim every expired session exactly once")
    void sweepersClaimEachSessionOnce() throws InterruptedException {
        for (int i = 0; i < 10_000; i++) {
            index.track("s-" + i, i); // due at i ms
        }
        ConcurrentLinkedQueue<String> claimed = new ConcurrentLinkedQueue<>();

        // 4 sweepers race over the same expired range while the clock is at 7,999.
        Threads.runConcurrently(4, () -> claimed.addAll(index.pollExpired(7_999)));

        List<String> all = new ArrayList<>(claimed);
        assertThat(all).hasSize(8_000).doesNotHaveDuplicates();
        assertThat(index.trackedCount()).isEqualTo(2_000);
    }
}
