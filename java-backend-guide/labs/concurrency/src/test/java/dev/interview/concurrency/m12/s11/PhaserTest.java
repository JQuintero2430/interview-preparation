package dev.interview.concurrency.m12.s11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.concurrent.Phaser;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class PhaserTest {

    @Test
    @DisplayName("M12 §11 · a Phaser advances when every registered party arrives and deregistered parties no longer"
            + " count")
    void advancesAndDeregisters() throws InterruptedException {
        Phaser phaser = new Phaser(3); // the test thread plays all three parties here
        assertThat(phaser.getPhase()).isZero();
        assertThat(phaser.arrive()).isZero();
        assertThat(phaser.arrive()).isZero();
        assertThat(phaser.getUnarrivedParties()).isEqualTo(1);
        assertThat(phaser.getPhase()).isZero();
        assertThat(phaser.arrive()).isZero(); // the last arrival advances the phase
        assertThat(phaser.getPhase()).isEqualTo(1);

        assertThat(phaser.arriveAndDeregister()).isEqualTo(1); // one party leaves for good
        assertThat(phaser.getRegisteredParties()).isEqualTo(2);
        phaser.arrive();
        phaser.arrive(); // two arrivals are now enough
        assertThat(phaser.getPhase()).isEqualTo(2);
    }

    @Test
    @DisplayName("M12 §11 · arriveAndAwaitAdvance waits for the other parties and returns the new phase")
    void arriveAndAwaitAdvance() throws InterruptedException {
        Phaser phaser = new Phaser(2);
        AtomicInteger seen = new AtomicInteger(-1);
        Thread party = Threads.startDaemon("party", () -> seen.set(phaser.arriveAndAwaitAdvance()));
        ThreadStates.awaitState(party, Thread.State.WAITING);
        // Phaser has its own wait queue, not AQS: the blocker is its queue node.
        assertThat(LockSupport.getBlocker(party).getClass().getName()).isEqualTo("java.util.concurrent.Phaser$QNode");
        assertThat(phaser.getArrivedParties()).isEqualTo(1);
        assertThat(phaser.arrive()).isZero();
        Threads.joinAll(Duration.ofSeconds(5), party);
        assertThat(seen).hasValue(1);
    }

    @Test
    @DisplayName("M12 §11 · a party registered mid-phase must also arrive before the phase advances")
    void registerMidPhase() {
        Phaser phaser = new Phaser(1);
        assertThat(phaser.register()).isZero(); // the phase it joins
        phaser.arrive();
        assertThat(phaser.getPhase()).isZero(); // still waiting for the newcomer
        phaser.arrive();
        assertThat(phaser.getPhase()).isEqualTo(1);
    }

    @Test
    @DisplayName("M12 §11 · by default the phaser terminates when the last party deregisters")
    void terminatesWhenEmpty() {
        Phaser phaser = new Phaser(2);
        phaser.arriveAndDeregister();
        assertThat(phaser.isTerminated()).isFalse();
        phaser.arriveAndDeregister();
        assertThat(phaser.isTerminated()).isTrue();
        assertThat(phaser.getPhase()).isNegative();
        assertThat(phaser.register()).isNegative(); // registration after termination has no effect
        assertThat(phaser.arriveAndAwaitAdvance()).isNegative(); // returns at once
    }

    @Test
    @DisplayName("M12 §11 · onAdvance returning true after a number of phases terminates the phaser")
    void onAdvanceTerminates() throws InterruptedException {
        int rounds = 3;
        AtomicInteger advances = new AtomicInteger();
        Phaser phaser = new Phaser(4) {
            @Override
            protected boolean onAdvance(int phase, int registeredParties) {
                advances.incrementAndGet();
                return phase >= rounds - 1 || registeredParties == 0;
            }
        };
        AtomicInteger work = new AtomicInteger();
        Threads.runConcurrently(4, () -> {
            do {
                work.incrementAndGet();
                phaser.arriveAndAwaitAdvance();
            } while (!phaser.isTerminated());
        });
        assertThat(advances).hasValue(rounds);
        assertThat(work).hasValue(4 * rounds);
        assertThat(phaser.isTerminated()).isTrue();
    }

    @Test
    @DisplayName("M12 §11 · arriving at a phaser with no registered parties throws IllegalStateException")
    void unregisteredArrival() {
        Phaser phaser = new Phaser();
        assertThatThrownBy(phaser::arrive).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("M12 §11 · a Phaser holds at most 65,535 registered parties")
    void partyLimit() {
        Phaser phaser = new Phaser();
        phaser.bulkRegister(65_535);
        assertThatThrownBy(phaser::register).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("M12 §11 · awaitAdvance keeps waiting when interrupted; the interrupt status is kept for the caller")
    void awaitAdvanceIgnoresInterrupt() throws InterruptedException {
        Phaser phaser = new Phaser(2);
        int phase = phaser.arrive();
        AtomicInteger returned = new AtomicInteger(-1);
        AtomicBoolean interruptedAfter = new AtomicBoolean();
        Thread watcher = Threads.startDaemon("watcher", () -> {
            returned.set(phaser.awaitAdvance(phase));
            interruptedAfter.set(Thread.currentThread().isInterrupted());
        });
        ThreadStates.awaitState(watcher, Thread.State.WAITING);
        watcher.interrupt();
        ThreadStates.awaitState(watcher, Thread.State.WAITING); // back to waiting, not ended
        assertThat(watcher.isAlive()).isTrue();
        phaser.arrive();
        Threads.joinAll(Duration.ofSeconds(5), watcher);
        assertThat(returned).hasValue(1);
        assertThat(interruptedAfter).isTrue();
    }

    @Test
    @DisplayName("M12 §11 · a timed awaitAdvance throws TimeoutException and leaves the phaser unchanged")
    void timedAwaitAdvance() {
        Phaser phaser = new Phaser(2);
        int phase = phaser.arrive();
        assertThatThrownBy(() -> phaser.awaitAdvanceInterruptibly(phase, 100, TimeUnit.MILLISECONDS))
                .isInstanceOf(TimeoutException.class);
        assertThat(phaser.getPhase()).isZero();
        assertThat(phaser.isTerminated()).isFalse();
        assertThat(phaser.getUnarrivedParties()).isEqualTo(1);
    }

    @RepeatedTest(20)
    @DisplayName("M12 §11 · workers that join and leave a Phaser at different rounds all finish")
    void dynamicParties() throws InterruptedException {
        Phaser phaser = new Phaser(1); // the coordinator
        AtomicInteger done = new AtomicInteger();
        Thread[] workers = new Thread[4];
        for (int w = 0; w < workers.length; w++) {
            int rounds = w + 1; // worker w stays for w + 1 phases
            phaser.register();
            workers[w] = Threads.startDaemon("worker-" + w, () -> {
                for (int r = 0; r < rounds - 1; r++) {
                    phaser.arriveAndAwaitAdvance();
                }
                done.incrementAndGet();
                phaser.arriveAndDeregister();
            });
        }
        phaser.arriveAndDeregister(); // the coordinator lets the workers proceed and leaves
        Threads.joinAll(Duration.ofSeconds(5), workers);
        assertThat(done).hasValue(4);
        assertThat(phaser.isTerminated()).isTrue();
    }
}
