package dev.interview.concurrency.m12.ex4;

import dev.interview.concurrency.m12.ex4.Inbox.Admission;
import dev.interview.concurrency.m12.ex4.Inbox.Work;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

// Exercise 12.4's solution: P producers hand items to K consumer threads through a bounded Inbox. submit waits for
// space (back-pressure) and offer waits at most its timeout. shutdown stops accepting and queues one stop per consumer
// behind the accepted items, so every accepted item is handled before the consumers end; shutdownNow stops accepting,
// interrupts the consumers and returns the items that no consumer took. A handler that throws fails only its item.
// The lifecycle mirrors ExecutorService (shutdown, shutdownNow, awaitTermination), with the queue and the consumers
// visible instead of hidden in a pool.
public final class Pipeline<T> {

    private final PipelineSpec spec;
    private final Inbox<T> inbox;
    private final ItemHandler<? super T> handler;
    private final FailureReporter<? super T> reporter;
    private final PipelineMetrics metrics = new PipelineMetrics();
    private final CountDownLatch started;
    private final List<Thread> consumers;
    private volatile boolean stopping; // set by shutdownNow: consumers end without taking more

    private Pipeline(PipelineSpec spec, ItemHandler<? super T> handler, FailureReporter<? super T> reporter) {
        this.spec = spec;
        this.inbox = new Inbox<>(spec.capacity(), spec.consumers());
        this.handler = Objects.requireNonNull(handler, "handler");
        this.reporter = Objects.requireNonNull(reporter, "reporter");
        this.started = new CountDownLatch(spec.consumers());
        this.consumers = IntStream.range(0, spec.consumers())
                .mapToObj(i -> Thread.ofPlatform()
                        .name(spec.name() + "-consumer-" + i)
                        .daemon()
                        .unstarted(this::consume))
                .toList();
    }

    // Builds the pipeline, then starts its consumers: no thread starts inside the constructor, so none can see a
    // partly constructed pipeline.
    public static <T> Pipeline<T> start(
            PipelineSpec spec, ItemHandler<? super T> handler, FailureReporter<? super T> reporter) {
        Pipeline<T> pipeline = new Pipeline<>(spec, handler, reporter);
        pipeline.consumers.forEach(Thread::start);
        return pipeline;
    }

    // Waits while the inbox is full. PipelineClosedException: the pipeline was shut down before or during the wait,
    // and the item was not accepted.
    public void submit(T item) throws InterruptedException {
        if (!admitted(inbox.put(item))) {
            throw new PipelineClosedException(spec.name());
        }
    }

    // Waits at most timeout for space. false: not accepted, because the inbox stayed full or the pipeline is shut down.
    public boolean offer(T item, Duration timeout) throws InterruptedException {
        return admitted(inbox.offer(item, timeout));
    }

    // true once every consumer thread is running, so a caller can start producing without sleeping first.
    public boolean awaitStarted(Duration timeout) throws InterruptedException {
        return started.await(timeout.toNanos(), TimeUnit.NANOSECONDS);
    }

    // Stops accepting; the consumers handle every accepted item, then each ends on its stop. Does not wait.
    public void shutdown() {
        inbox.close();
    }

    // Stops accepting, interrupts the consumers and returns the accepted items no consumer had taken, in queue order.
    // An item a consumer was handling at that moment is processed or, if its handler fails, reported as failed.
    public List<T> shutdownNow() {
        inbox.close();
        stopping = true;
        consumers.forEach(Thread::interrupt);
        return inbox.drainItems();
    }

    // Graceful first, then immediate: shutdown, wait up to grace for the consumers, and if they are still running,
    // shutdownNow. Returns what shutdownNow handed back; after a graceful finish, whatever is still queued, which is
    // nothing unless consumers died from an Error. It does not wait after shutdownNow: an item a consumer was handling
    // may be reported after stop returns, so a caller that must see it reported calls awaitTermination with a short
    // second bound.
    public List<T> stop(Duration grace) throws InterruptedException {
        shutdown();
        return awaitTermination(grace) ? inbox.drainItems() : shutdownNow();
    }

    // true if every consumer thread has ended within the timeout, which is shared by all of them.
    public boolean awaitTermination(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        boolean allEnded = true;
        for (Thread consumer : consumers) {
            allEnded &= consumer.join(Duration.ofNanos(Math.max(0, deadline - System.nanoTime())));
        }
        return allEnded;
    }

    public boolean isShutdown() {
        return !inbox.isOpen();
    }

    // Accepted items waiting for a consumer (plus one stop per consumer still queued after shutdown).
    public int queued() {
        return inbox.size();
    }

    public PipelineMetrics.Snapshot metrics() {
        return metrics.snapshot();
    }

    private boolean admitted(Admission admission) {
        if (admission == Admission.ACCEPTED) {
            metrics.accepted();
            return true;
        }
        metrics.rejected();
        return false;
    }

    private void consume() {
        started.countDown();
        try {
            while (!stopping && inbox.take() instanceof Work<T>(T item)) {
                process(item);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // shutdownNow: end now; shutdownNow drains what is left
        }
    }

    private void process(T item) {
        try {
            handler.handle(item);
            metrics.processed();
        } catch (Exception e) {
            metrics.failed();
            // Clear the interrupt while reporting, so a reporter that waits (a put, a database write) is not cut short
            // and the item reaches it; then restore it, so the next take ends this consumer.
            boolean interrupted = Thread.interrupted() || e instanceof InterruptedException;
            report(item, e);
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void report(T item, Exception cause) {
        try {
            reporter.report(item, cause);
        } catch (RuntimeException reporterFailed) {
            // The failure is still counted; a reporter that throws must not end the consumer as well.
        }
    }
}
