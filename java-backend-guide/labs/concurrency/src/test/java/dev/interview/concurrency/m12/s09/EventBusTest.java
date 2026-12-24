package dev.interview.concurrency.m12.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class EventBusTest {

    private final EventBus<String> bus = new EventBus<>();
    private final List<String> received = new CopyOnWriteArrayList<>();

    @Test
    @DisplayName("M12 §9 · adding a listener during dispatch neither throws nor changes the current dispatch")
    void subscribeDuringDispatch() {
        Consumer<String> late = event -> received.add("late:" + event);
        AtomicReference<EventBus.Subscription> lateSubscription = new AtomicReference<>();
        bus.subscribe(event -> {
            received.add("first:" + event);
            if (lateSubscription.get() == null) {
                lateSubscription.set(bus.subscribe(late)); // re-entrant change of the list being iterated
            }
        });
        bus.subscribe(event -> received.add("second:" + event));

        assertThat(bus.publish("e1")).isEqualTo(2);
        assertThat(bus.publish("e2")).isEqualTo(3);

        assertThat(received).containsExactly("first:e1", "second:e1", "first:e2", "second:e2", "late:e2");
    }

    @Test
    @DisplayName("M12 §9 · a listener that cancels itself during dispatch does not stop the others")
    void cancelDuringDispatch() {
        AtomicReference<EventBus.Subscription> oneShot = new AtomicReference<>();
        bus.subscribe(event -> received.add("audit:" + event));
        oneShot.set(bus.subscribe(event -> {
            received.add("once:" + event);
            oneShot.get().cancel();
        }));
        bus.subscribe(event -> received.add("metrics:" + event));

        assertThat(bus.publish("e1")).isEqualTo(3);
        assertThat(bus.publish("e2")).isEqualTo(2);

        // With an ArrayList, the 04 §7 bug: the loop would end early and "metrics" would miss e1.
        assertThat(received).containsExactly("audit:e1", "once:e1", "metrics:e1", "audit:e2", "metrics:e2");
    }

    @RepeatedTest(20)
    @DisplayName("M12 §9 · subscribing from several threads while others publish loses no listener and never throws")
    void concurrentSubscribeAndPublish() throws InterruptedException {
        bus.subscribe(event -> {});
        Thread[] publishers = new Thread[2];
        AtomicReference<Throwable> failure = new AtomicReference<>();
        for (int p = 0; p < publishers.length; p++) {
            publishers[p] = Threads.startDaemon("publisher-" + p, () -> {
                try {
                    for (int i = 0; i < 2_000; i++) {
                        bus.publish("event");
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                }
            });
        }

        Threads.runConcurrently(4, () -> {
            for (int i = 0; i < 100; i++) {
                bus.subscribe(event -> {});
            }
        });
        Threads.joinAll(Threads.DEFAULT_BOUND, publishers);

        assertThat(failure.get()).isNull();
        assertThat(bus.listenerCount()).isEqualTo(401);
        assertThat(bus.publish("last")).isEqualTo(401);
    }
}
