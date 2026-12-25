package dev.interview.concurrency.m12.s11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Exchanger;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class ExchangerTest {

    @Test
    @DisplayName("M12 §11 · Exchanger swaps two objects between two threads")
    void swaps() throws Exception {
        Exchanger<String> exchanger = new Exchanger<>();
        AtomicReference<String> gotByOther = new AtomicReference<>();
        Thread other = Threads.startDaemon("other", () -> {
            try {
                gotByOther.set(exchanger.exchange("from-other", 5, TimeUnit.SECONDS));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        String gotByTest = exchanger.exchange("from-test", 5, TimeUnit.SECONDS);
        Threads.joinAll(Duration.ofSeconds(5), other);
        assertThat(gotByTest).isEqualTo("from-other");
        assertThat(gotByOther).hasValue("from-test");
    }

    @Test
    @DisplayName("M12 §11 · a timed exchange with no partner throws TimeoutException within its bound")
    void timesOutAlone() {
        Exchanger<String> exchanger = new Exchanger<>();
        long start = System.nanoTime();
        assertThatThrownBy(() -> exchanger.exchange("alone", 100, TimeUnit.MILLISECONDS))
                .isInstanceOf(TimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @RepeatedTest(20)
    @DisplayName("M12 §11 · double buffering: a filler and a drainer swap buffers and every item arrives once, in"
            + " order")
    void doubleBuffering() throws InterruptedException {
        Exchanger<List<Integer>> exchanger = new Exchanger<>();
        List<Integer> drained = new ArrayList<>(); // touched only by the drainer, read after join
        int items = 1_000;
        int size = 8;

        Thread filler = Threads.startDaemon("filler", () -> {
            List<Integer> buffer = new ArrayList<>();
            for (int i = 0; i < items; i++) {
                buffer.add(i);
                if (buffer.size() == size || i == items - 1) {
                    buffer = swap(exchanger, buffer); // hand over the full one, get an empty one back
                }
            }
            swap(exchanger, List.of()); // an empty list ends the drainer
        });
        Thread drainer = Threads.startDaemon("drainer", () -> {
            List<Integer> buffer = new ArrayList<>();
            while (true) {
                buffer = swap(exchanger, buffer); // hand back the emptied one, get a full one
                if (buffer.isEmpty()) {
                    return;
                }
                drained.addAll(buffer);
                buffer.clear();
            }
        });
        Threads.joinAll(Duration.ofSeconds(5), filler, drainer);
        assertThat(drained).hasSize(items).isSorted().doesNotHaveDuplicates();
    }

    private static List<Integer> swap(Exchanger<List<Integer>> exchanger, List<Integer> buffer) {
        try {
            return exchanger.exchange(buffer, 5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
