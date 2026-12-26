package dev.interview.concurrency.m12.outputs;

import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

// Q12.26: the order-ingest service. Request threads hand each accepted order to a writer thread through a queue, and
// the writer stores it in the order database. The incident version uses new LinkedBlockingQueue<>(): during a
// database outage the writer stops taking, every order is still "accepted", and the backlog lives in the heap until
// the JVM dies with it. The fix bounds the queue and lets a request wait a short time for space; if none frees up,
// the order is refused with an error the client sees and retries. An order is either queued or refused, so no order
// the service acknowledged can be lost to an overflow.
public final class Q12_26 {

    private Q12_26() {}

    public record Order(long id, long cents) {}

    public enum Admission {
        QUEUED,
        REFUSED
    }

    public interface OrderIngest {
        // The request thread's side: QUEUED means acknowledged to the client.
        Admission accept(Order order) throws InterruptedException;

        // The writer thread's side.
        Order next() throws InterruptedException;

        int backlog();

        int remainingCapacity();
    }

    // The incident: the unbounded default. accept never waits and never refuses, so a stalled writer becomes heap.
    public static final class UnboundedIngest implements OrderIngest {
        private final BlockingQueue<Order> queue = new LinkedBlockingQueue<>();

        @Override
        public Admission accept(Order order) throws InterruptedException {
            queue.put(order); // capacity Integer.MAX_VALUE: returns at once
            return Admission.QUEUED;
        }

        @Override
        public Order next() throws InterruptedException {
            return queue.take();
        }

        @Override
        public int backlog() {
            return queue.size();
        }

        @Override
        public int remainingCapacity() {
            return queue.remainingCapacity();
        }
    }

    // The fix: a bound sized to what the heap can spare, and a wait of at most maxWait (shorter than the request's
    // deadline) for space. A refused order was never acknowledged, so the client still owns it.
    public static final class BoundedIngest implements OrderIngest {
        private final BlockingQueue<Order> queue;
        private final Duration maxWait;
        private final LongAdder refused = new LongAdder();

        public BoundedIngest(int capacity, Duration maxWait) {
            this.queue = new ArrayBlockingQueue<>(capacity);
            this.maxWait = maxWait;
        }

        @Override
        public Admission accept(Order order) throws InterruptedException {
            if (queue.offer(order, maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
                return Admission.QUEUED;
            }
            refused.increment(); // exported as a metric: the overload is visible where it starts
            return Admission.REFUSED;
        }

        @Override
        public Order next() throws InterruptedException {
            return queue.take();
        }

        @Override
        public int backlog() {
            return queue.size();
        }

        @Override
        public int remainingCapacity() {
            return queue.remainingCapacity();
        }

        public long refusedCount() {
            return refused.sum();
        }
    }
}
