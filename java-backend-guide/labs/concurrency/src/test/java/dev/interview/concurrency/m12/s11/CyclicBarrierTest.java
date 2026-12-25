package dev.interview.concurrency.m12.s11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class CyclicBarrierTest {

    @RepeatedTest(20)
    @DisplayName("M12 §11 · CyclicBarrier runs its action once per trip in one of the parties and resets")
    void actionOncePerTrip() throws InterruptedException {
        AtomicInteger actions = new AtomicInteger();
        List<String> actionThreads = new CopyOnWriteArrayList<>(); // one entry per trip, in trip order
        CyclicBarrier barrier = new CyclicBarrier(3, () -> {
            actions.incrementAndGet();
            actionThreads.add(Thread.currentThread().getName());
        });
        ConcurrentLinkedQueue<Integer> indexes = new ConcurrentLinkedQueue<>();
        Map<String, Integer> lastIndex = new ConcurrentHashMap<>();

        Threads.runConcurrently(3, () -> {
            for (int trip = 0; trip < 2; trip++) {
                int index = await(barrier);
                indexes.add(index);
                lastIndex.put(Thread.currentThread().getName() + "#" + trip, index);
            }
        });

        assertThat(actions).hasValue(2);
        assertThat(actionThreads).allMatch(name -> name.startsWith("worker-")); // a party, not a separate thread
        // Arrival indexes per trip are parties - 1 (first) down to 0 (last): {2, 1, 0} twice.
        assertThat(indexes).containsExactlyInAnyOrder(2, 1, 0, 2, 1, 0);
        // The action ran in the thread whose await returned 0, the last to arrive.
        assertThat(lastIndex.get(actionThreads.get(0) + "#0")).isZero();
        assertThat(lastIndex.get(actionThreads.get(1) + "#1")).isZero();
        assertThat(barrier.isBroken()).isFalse();
        assertThat(barrier.getNumberWaiting()).isZero();
    }

    @Test
    @DisplayName("M12 §11 · an interrupted party breaks the barrier and the others get BrokenBarrierException")
    void interruptBreaksBarrier() throws InterruptedException {
        CyclicBarrier barrier = new CyclicBarrier(3);
        AtomicReference<Throwable> first = new AtomicReference<>();
        AtomicReference<Throwable> second = new AtomicReference<>();
        Thread a = Threads.startDaemon("party-a", () -> first.set(awaitCatching(barrier)));
        ThreadStates.awaitState(a, Thread.State.WAITING);
        Thread b = Threads.startDaemon("party-b", () -> second.set(awaitCatching(barrier)));
        ThreadStates.awaitState(b, Thread.State.WAITING);
        // A barrier party waits on the trip Condition of the barrier's ReentrantLock.
        assertThat(LockSupport.getBlocker(a).getClass().getName())
                .isEqualTo("java.util.concurrent.locks.AbstractQueuedSynchronizer$ConditionObject");
        assertThat(barrier.getNumberWaiting()).isEqualTo(2);

        b.interrupt();
        Threads.joinAll(Duration.ofSeconds(5), a, b);

        assertThat(second.get()).isInstanceOf(InterruptedException.class);
        assertThat(first.get()).isInstanceOf(BrokenBarrierException.class);
        assertThat(barrier.isBroken()).isTrue();
        // A party arriving later fails at once; the barrier stays broken until reset.
        assertThatThrownBy(barrier::await).isInstanceOf(BrokenBarrierException.class);
        barrier.reset();
        assertThat(barrier.isBroken()).isFalse();
    }

    @Test
    @DisplayName("M12 §11 · a party that times out gets TimeoutException and the others BrokenBarrierException")
    void timeoutBreaksBarrier() throws InterruptedException {
        CyclicBarrier barrier = new CyclicBarrier(3);
        AtomicReference<Throwable> patient = new AtomicReference<>();
        Thread a = Threads.startDaemon("patient", () -> patient.set(awaitCatching(barrier)));
        ThreadStates.awaitState(a, Thread.State.WAITING);

        long start = System.nanoTime();
        assertThatThrownBy(() -> barrier.await(100, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        Threads.joinAll(Duration.ofSeconds(5), a);
        assertThat(patient.get()).isInstanceOf(BrokenBarrierException.class);
        assertThat(barrier.isBroken()).isTrue();
    }

    @Test
    @DisplayName("M12 §11 · reset while a party waits gives it BrokenBarrierException and leaves the barrier usable")
    void resetWhileWaiting() throws InterruptedException {
        CyclicBarrier barrier = new CyclicBarrier(2);
        AtomicReference<Throwable> waiting = new AtomicReference<>();
        Thread a = Threads.startDaemon("waiting", () -> waiting.set(awaitCatching(barrier)));
        ThreadStates.awaitState(a, Thread.State.WAITING);
        barrier.reset();
        Threads.joinAll(Duration.ofSeconds(5), a);
        assertThat(waiting.get()).isInstanceOf(BrokenBarrierException.class);
        assertThat(barrier.isBroken()).isFalse();

        Threads.runConcurrently(2, () -> await(barrier)); // a full trip after the reset
        assertThat(barrier.isBroken()).isFalse();
    }

    @Test
    @DisplayName("M12 §11 · a barrier action that throws breaks the barrier: the last party gets the exception")
    void throwingActionBreaksBarrier() throws InterruptedException {
        CyclicBarrier barrier = new CyclicBarrier(2, () -> {
            throw new IllegalStateException("merge failed");
        });
        AtomicReference<Throwable> waiting = new AtomicReference<>();
        Thread a = Threads.startDaemon("waiting", () -> waiting.set(awaitCatching(barrier)));
        ThreadStates.awaitState(a, Thread.State.WAITING);

        assertThatThrownBy(barrier::await)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("merge failed");
        Threads.joinAll(Duration.ofSeconds(5), a);
        assertThat(waiting.get()).isInstanceOf(BrokenBarrierException.class);
        assertThat(barrier.isBroken()).isTrue();
    }

    private static int await(CyclicBarrier barrier) {
        try {
            return barrier.await(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Throwable awaitCatching(CyclicBarrier barrier) {
        try {
            barrier.await();
            return null;
        } catch (InterruptedException | BrokenBarrierException e) {
            return e;
        }
    }
}
