package dev.interview.concurrency.m11.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MonitorOwnershipTest {

    @Test
    @DisplayName("M11 §6 · a synchronized method locks this: a second thread is BLOCKED on another synchronized method"
            + " of the same object")
    void synchronizedMethod_locksThisObject() throws InterruptedException {
        SeatCounter counter = new SeatCounter("Hall A");
        Thread booker;

        // A synchronized statement on the instance takes the same monitor that book() needs (JLS 8.4.3.6).
        try (MonitorHolder holder = MonitorHolder.hold(counter)) {
            booker = Workers.start("m11-s06-booker", counter::book);
            ThreadStates.awaitState(booker, Thread.State.BLOCKED);
            assertThat(Thread.holdsLock(counter))
                    .as("the test thread does not hold it")
                    .isFalse();
        }

        Workers.assertFinishes(booker);
        assertThat(counter.booked()).isEqualTo(1);
    }

    @Test
    @DisplayName("M11 §6 · an unsynchronized method and a synchronized method of another instance still run")
    void otherCode_runsWhileOneInstanceIsLocked() throws InterruptedException {
        SeatCounter locked = new SeatCounter("Hall A");
        SeatCounter other = new SeatCounter("Hall B");
        AtomicReference<String> venue = new AtomicReference<>();

        try (MonitorHolder holder = MonitorHolder.hold(locked)) {
            Workers.runAndAssertFinishes("m11-s06-reader", () -> venue.set(locked.venue()));
            Workers.runAndAssertFinishes("m11-s06-other", other::book);
            Workers.runAndAssertFinishes("m11-s06-static", SeatCounter::countersOpened);
        }

        assertThat(venue).hasValue("Hall A");
        assertThat(other.booked()).isEqualTo(1);
    }

    @Test
    @DisplayName("M11 §6 · a static synchronized method locks the Class object, independent of instance locks")
    void staticSynchronized_locksTheClassObject() throws InterruptedException {
        SeatCounter counter = new SeatCounter("Hall C");
        AtomicInteger opened = new AtomicInteger(-1);
        Thread staticCaller;

        try (MonitorHolder holder = MonitorHolder.hold(SeatCounter.class)) {
            staticCaller = Workers.start("m11-s06-static", () -> opened.set(SeatCounter.countersOpened()));
            ThreadStates.awaitState(staticCaller, Thread.State.BLOCKED);
            // The instance monitor is a different monitor: book() is not affected by the class lock.
            Workers.runAndAssertFinishes("m11-s06-booker", counter::book);
        }

        Workers.assertFinishes(staticCaller);
        assertThat(opened.get()).isPositive();
        assertThat(counter.booked()).isEqualTo(1);
    }

    @Test
    @DisplayName("M11 §6 · interrupting a BLOCKED thread does not end its wait for the monitor")
    void interrupt_doesNotAbortMonitorEntry() throws InterruptedException {
        SeatCounter counter = new SeatCounter("Hall D");
        AtomicBoolean interruptedAfterBooking = new AtomicBoolean();
        Thread booker;

        try (MonitorHolder holder = MonitorHolder.hold(counter)) {
            booker = Workers.start("m11-s06-booker", () -> {
                counter.book();
                interruptedAfterBooking.set(Thread.currentThread().isInterrupted());
            });
            ThreadStates.awaitState(booker, Thread.State.BLOCKED);
            booker.interrupt();
            // No exception and no early return: the thread is still waiting for the monitor, with its flag set.
            assertThat(booker.isInterrupted()).isTrue();
            assertThat(booker.getState()).isEqualTo(Thread.State.BLOCKED);
        }

        Workers.assertFinishes(booker);
        assertThat(counter.booked()).isEqualTo(1);
        assertThat(interruptedAfterBooking).isTrue();
    }
}
