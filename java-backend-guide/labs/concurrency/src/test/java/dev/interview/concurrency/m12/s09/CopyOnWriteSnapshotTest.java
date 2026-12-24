package dev.interview.concurrency.m12.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class CopyOnWriteSnapshotTest {

    @Test
    @DisplayName("M12 §9 · a CopyOnWriteArrayList iterator sees the snapshot taken when it was created")
    void iteratorSeesItsSnapshot() {
        List<String> list = new CopyOnWriteArrayList<>(List.of("a", "b", "c"));
        Iterator<String> snapshot = list.iterator();

        list.add("d");
        list.remove("a");
        list.set(0, "B");

        List<String> seen = new ArrayList<>();
        snapshot.forEachRemaining(seen::add);
        assertThat(seen).containsExactly("a", "b", "c");
        assertThat(list).containsExactly("B", "c", "d");
    }

    @Test
    @DisplayName("M12 §9 · a CopyOnWriteArrayList iterator rejects remove with UnsupportedOperationException")
    void iteratorRejectsChanges() {
        List<String> list = new CopyOnWriteArrayList<>(List.of("a", "b"));
        ListIterator<String> iterator = list.listIterator();
        iterator.next();

        assertThatThrownBy(iterator::remove).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> iterator.set("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> iterator.add("x")).isInstanceOf(UnsupportedOperationException.class);
        // The list itself still accepts the change; removeIf is the way to filter it.
        assertThat(list.removeIf("a"::equals)).isTrue();
        assertThat(list).containsExactly("b");
    }

    @RepeatedTest(20)
    @DisplayName("M12 §9 · every snapshot taken during concurrent appends is a prefix of the final list")
    void snapshotsArePrefixes() throws InterruptedException {
        CopyOnWriteArrayList<Integer> list = new CopyOnWriteArrayList<>();
        AtomicInteger next = new AtomicInteger();
        List<List<Integer>> snapshots = new CopyOnWriteArrayList<>();
        Thread reader = Threads.startDaemon("reader", () -> {
            for (int i = 0; i < 200; i++) {
                snapshots.add(new ArrayList<>(list)); // the copy constructor iterates one snapshot
            }
        });

        Threads.runConcurrently(4, () -> {
            for (int i = 0; i < 500; i++) {
                list.add(next.getAndIncrement());
            }
        });
        Threads.joinAll(Threads.DEFAULT_BOUND, reader);

        // Guaranteed: each write publishes a whole new array, so a reader sees some complete earlier state; with
        // appends only, every earlier state is a prefix of the final one.
        assertThat(list).hasSize(2_000).doesNotHaveDuplicates();
        for (List<Integer> snapshot : snapshots) {
            assertThat(list.subList(0, snapshot.size())).isEqualTo(snapshot);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M12 §9 · CopyOnWriteArraySet.add from many threads stores each value once")
    void setAddIsAtomic() throws InterruptedException {
        CopyOnWriteArraySet<Integer> set = new CopyOnWriteArraySet<>();

        Threads.runConcurrently(8, () -> {
            for (int i = 0; i < 100; i++) {
                set.add(i); // addIfAbsent under the list's lock
            }
        });

        assertThat(set).hasSize(100);
    }

    @Test
    @DisplayName("M12 §9 · each add to a CopyOnWriteArrayList allocates a new array as long as the list")
    void eachWriteCopiesTheArray() {
        Object element = new Object();
        List<Object> copyOnWrite = new CopyOnWriteArrayList<>(Collections.nCopies(100_000, element));
        List<Object> plain = new ArrayList<>(200_000);
        plain.addAll(copyOnWrite);

        long copyOnWriteBytes = allocatedBy(() -> copyOnWrite.add(element));
        long plainBytes = allocatedBy(() -> plain.add(element));

        // 100,001 references take at least 4 bytes each, whatever the reference size.
        assertThat(copyOnWriteBytes).isGreaterThanOrEqualTo(400_004L);
        // The ArrayList has spare capacity, so its add allocates no array at all.
        assertThat(plainBytes).isLessThan(100_000L);
    }

    @Test
    @DisplayName("M12 §9 · CopyOnWriteArrayList accepts null elements")
    void acceptsNull() {
        List<String> list = new CopyOnWriteArrayList<>();
        list.add(null);
        assertThat(list).containsExactly((String) null);
    }

    private static long allocatedBy(Runnable action) {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        action.run();
        return threads.getCurrentThreadAllocatedBytes() - before;
    }
}
