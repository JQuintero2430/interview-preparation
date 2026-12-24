package dev.interview.concurrency.m12.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class StripedLocksTest {

    @Test
    @DisplayName("M12 §7 · StripedLocks rounds the stripe count up to a power of two and gives one key one lock")
    void powerOfTwoAndStableMapping() {
        assertThat(new StripedLocks(1).stripes()).isEqualTo(1);
        assertThat(new StripedLocks(16).stripes()).isEqualTo(16);
        assertThat(new StripedLocks(17).stripes()).isEqualTo(32);
        assertThatThrownBy(() -> new StripedLocks(0)).isInstanceOf(IllegalArgumentException.class);

        StripedLocks locks = new StripedLocks(16);
        assertThat(locks.lockFor("account-42")).isSameAs(locks.lockFor(new String("account-42")));
    }

    @RepeatedTest(20)
    @DisplayName("M12 §7 · plain per-key counters guarded by striped locks lose no update")
    void perKeyCountsAreExact() throws InterruptedException {
        StripedLocks locks = new StripedLocks(4);
        Map<String, long[]> counts = new HashMap<>();
        for (int k = 0; k < 32; k++) {
            counts.put("key-" + k, new long[1]);
        }
        AtomicInteger ids = new AtomicInteger();

        Threads.runConcurrently(8, () -> {
            int id = ids.getAndIncrement();
            for (int i = 0; i < 4_000; i++) {
                String key = "key-" + ((id + i) % 32);
                locks.withLock(key, () -> ++counts.get(key)[0]);
            }
        });

        // 8 threads × 4,000 updates spread evenly over 32 keys: 1,000 per key.
        assertThat(counts.values()).allSatisfy(count -> assertThat(count[0]).isEqualTo(1_000));
    }
}
