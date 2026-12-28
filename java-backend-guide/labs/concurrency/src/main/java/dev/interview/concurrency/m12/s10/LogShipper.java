package dev.interview.concurrency.m12.s10;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

// M12 §10: request threads hand log lines to one shipping thread through a bounded queue. Request threads must never
// wait for the log sink, so log() uses the non-blocking offer: when the queue is full the sink is behind, and the
// line is dropped and counted instead of queued in memory. The shipping thread waits with a timed poll (so it can
// notice close()) and then takes the rest of a batch with drainTo, which never blocks. A sink that throws loses only
// that batch, which is counted: the shipping thread lives on.
public final class LogShipper {

    private static final long POLL_MILLIS = 50;

    private final BlockingQueue<String> lines;
    private final Consumer<List<String>> sink;
    private final int batchSize;
    private final LongAdder dropped = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final Thread shipper;
    private volatile boolean closed;

    public LogShipper(int capacity, int batchSize, Consumer<List<String>> sink) {
        this.lines = new ArrayBlockingQueue<>(capacity);
        this.sink = sink;
        this.batchSize = batchSize;
        this.shipper = Thread.ofPlatform().name("log-shipper").daemon().start(this::shipUntilClosed);
    }

    // Never blocks. Returns false, and counts the line, when the queue is full or the shipper is closed.
    public boolean log(String line) {
        if (closed || !lines.offer(line)) {
            dropped.increment();
            return false;
        }
        return true;
    }

    public long droppedCount() {
        return dropped.sum();
    }

    // Lines that were accepted but lost because the sink threw on their batch.
    public long failedCount() {
        return failed.sum();
    }

    public int queuedCount() {
        return lines.size();
    }

    // Ships every line accepted before this call, then stops the shipping thread. Returns false if the thread is
    // still running after the bound (the sink is stuck). A log() racing this call can still slip a line into the queue
    // after the shipper's last look: it is neither shipped nor dropped, and queuedCount() shows it.
    public boolean close(Duration bound) throws InterruptedException {
        closed = true;
        return shipper.join(bound); // join's own result: isAlive() right after it can still read true
    }

    private void shipUntilClosed() {
        List<String> batch = new ArrayList<>(batchSize);
        try {
            while (!closed || !lines.isEmpty()) {
                String first = lines.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
                if (first != null) {
                    batch.add(first);
                    lines.drainTo(batch, batchSize - 1);
                    ship(List.copyOf(batch));
                    batch.clear();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // nobody interrupts this thread except to abandon it
        }
    }

    private void ship(List<String> batch) {
        try {
            sink.accept(batch);
        } catch (RuntimeException e) {
            failed.add(batch.size()); // the batch is lost, and counted; the shipper lives on
        }
    }
}
