package dev.interview.concurrency.m12.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

// M12 §6: setRelease/getAcquire as a publication edge. The test asserts only the guarantee (a reader that sees the
// reference sees the fields written before setRelease); what weaker modes allow is claimed from the Javadoc, never
// tested.
class ReleaseAcquireTest {

    // Deliberately mutable with plain fields: only the release/acquire pair makes the reader see them filled in.
    static final class PriceList {
        String currency;
        long basePriceCents;
        int version;
    }

    @RepeatedTest(50)
    @DisplayName("M12 §6 · setRelease and getAcquire publish an object to another thread")
    void releaseAcquirePublishesTheObject() throws InterruptedException {
        Handoff<PriceList> handoff = new Handoff<>();
        AtomicReference<String> seen = new AtomicReference<>();
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();

        Thread reader = Threads.startDaemon("reader", () -> {
            PriceList list;
            while ((list = handoff.poll()) == null && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            seen.set(list == null ? "nothing" : list.currency + "/" + list.basePriceCents + "/" + list.version);
        });
        Thread writer = Threads.startDaemon("writer", () -> {
            PriceList list = new PriceList();
            list.currency = "EUR";
            list.basePriceCents = 1_999;
            list.version = 3;
            handoff.publish(list);
        });
        Threads.joinAll(Duration.ofSeconds(10), writer, reader);

        assertThat(seen.get()).isEqualTo("EUR/1999/3");
    }
}
