package dev.interview.concurrency.m12.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class SynchronizedListTest {

    private final List<Integer> list = Collections.synchronizedList(new ArrayList<>(List.of(1, 2, 3)));

    @Test
    @DisplayName("M12 §9 · iterating a synchronizedList while another thread adds needs the list's lock")
    void iterationUnderTheListLock() throws InterruptedException {
        List<Integer> seen = new ArrayList<>();
        Thread adder;
        synchronized (list) { // the wrapper is its own mutex
            Iterator<Integer> iterator = list.iterator();
            seen.add(iterator.next());
            adder = Threads.startDaemon("adder", () -> list.add(4));
            // add() needs the same monitor, so it waits until the loop is finished.
            ThreadStates.awaitState(adder, Thread.State.BLOCKED);
            iterator.forEachRemaining(seen::add);
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, adder);

        assertThat(seen).containsExactly(1, 2, 3);
        assertThat(list).containsExactly(1, 2, 3, 4);
    }

    @Test
    @DisplayName("M12 §9 · synchronizedList.forEach holds the list's lock, its iterator does not")
    void forEachLocksIteratorDoesNot() throws InterruptedException {
        CountDownLatch inCallback = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread looper = Threads.startDaemon(
                "looper",
                () -> list.forEach(element -> {
                    inCallback.countDown();
                    awaitQuietly(release);
                }));
        inCallback.await();
        Thread blockedAdder = Threads.startDaemon("blocked-adder", () -> list.add(4));
        ThreadStates.awaitState(blockedAdder, Thread.State.BLOCKED);
        release.countDown();
        Threads.joinAll(Threads.DEFAULT_BOUND, looper, blockedAdder);

        // The iterator is the backing ArrayList's: no lock is held between next() calls.
        Iterator<Integer> iterator = list.iterator();
        iterator.next();
        Thread freeAdder = Threads.startDaemon("free-adder", () -> list.add(5));
        Threads.joinAll(Threads.DEFAULT_BOUND, freeAdder);
        assertThatThrownBy(iterator::next).isInstanceOf(ConcurrentModificationException.class);
        assertThat(list).containsExactly(1, 2, 3, 4, 5);
    }

    @RepeatedTest(20)
    @DisplayName("M12 §9 · without the lock, iterating while another thread adds either completes or throws CME")
    void iterationWithoutTheLock() throws InterruptedException {
        List<Integer> shared = Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < 10_000; i++) {
            shared.add(i);
        }
        CountDownLatch go = new CountDownLatch(1);
        Thread adder = Threads.startDaemon("adder", () -> {
            awaitQuietly(go);
            for (int i = 0; i < 10_000; i++) {
                shared.add(i);
            }
        });

        AtomicReference<Throwable> outcome = new AtomicReference<>();
        go.countDown();
        try {
            long sum = 0;
            for (Integer value : shared) { // the bug: no synchronized (shared) around the loop
                sum += value == null ? 0 : value;
            }
            assertThat(sum).isNotNegative();
        } catch (ConcurrentModificationException e) {
            outcome.set(e);
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, adder);

        // Permitted set: the loop finished, or it threw ConcurrentModificationException (best effort, Javadoc).
        // Which one happens is not asserted.
        assertThat(outcome.get())
                .satisfiesAnyOf(
                        failure -> assertThat(failure).isNull(),
                        failure -> assertThat(failure).isInstanceOf(ConcurrentModificationException.class));
        assertThat(shared).hasSize(20_000);
    }

    @Test
    @DisplayName("M12 §9 · holding the list's lock does not stop the loop body itself: a reentrant add throws CME")
    void reentrantAddInsideTheLockedLoop() {
        assertThatThrownBy(() -> {
                    synchronized (list) { // the monitor is reentrant, so the same thread may still add
                        for (Integer value : list) {
                            if (value == 1) {
                                list.add(4); // a listener that subscribes during dispatch
                            }
                        }
                    }
                })
                .isInstanceOf(ConcurrentModificationException.class);
        assertThat(list).containsExactly(1, 2, 3, 4);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
