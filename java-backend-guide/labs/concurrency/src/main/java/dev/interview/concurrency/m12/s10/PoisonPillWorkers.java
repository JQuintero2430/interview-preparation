package dev.interview.concurrency.m12.s10;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.stream.IntStream;

// M12 §10: K consumer threads take work from one bounded queue. Producers call submit, which blocks while the queue is
// full: that wait is the back-pressure. finish() puts one Stop message per consumer behind the queued work, so each
// consumer drains what was submitted before it and then ends on its own Stop. A handler that throws fails only its
// item, so one bad item cannot kill a consumer and leave the producers blocked forever.
public final class PoisonPillWorkers<T> {

    private sealed interface Message<T> permits Work, Stop {}

    private record Work<T>(T item) implements Message<T> {}

    private record Stop<T>() implements Message<T> {}

    private final BlockingQueue<Message<T>> queue;
    private final Consumer<? super T> handler;
    private final List<Thread> consumers;
    private final LongAdder failed = new LongAdder();

    public PoisonPillWorkers(int capacity, int consumerCount, Consumer<? super T> handler) {
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.handler = handler;
        this.consumers = IntStream.range(0, consumerCount)
                .mapToObj(
                        i -> Thread.ofPlatform().name("consumer-" + i).daemon().start(this::consume))
                .toList();
    }

    // Blocks while the queue is full. Must not be called after finish.
    public void submit(T item) throws InterruptedException {
        queue.put(new Work<>(item));
    }

    // Queues one Stop per consumer and waits for every consumer to end, all within one bound. false: a Stop found no
    // space in time (the queue stayed full, so a consumer is stuck), or a consumer was still running at the deadline.
    public boolean finish(Duration bound) throws InterruptedException {
        long deadline = System.nanoTime() + bound.toNanos();
        for (int i = 0; i < consumers.size(); i++) {
            if (!queue.offer(new Stop<>(), remaining(deadline), TimeUnit.NANOSECONDS)) {
                return false;
            }
        }
        boolean allEnded = true;
        for (Thread consumer : consumers) { // join's own result: isAlive() right after it can still read true
            allEnded &= consumer.join(Duration.ofNanos(Math.max(1, remaining(deadline))));
        }
        return allEnded;
    }

    public long failedCount() {
        return failed.sum();
    }

    private void consume() {
        try {
            while (queue.take() instanceof Work<T>(T item)) {
                process(item);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // stopping on interrupt, without draining, is Ex12.4's shutdownNow
        }
    }

    private void process(T item) {
        try {
            handler.accept(item);
        } catch (RuntimeException e) {
            failed.increment(); // the item failed; the consumer lives on
        }
    }

    private static long remaining(long deadline) {
        return deadline - System.nanoTime();
    }
}
