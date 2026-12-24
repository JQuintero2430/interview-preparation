package dev.interview.concurrency.m12.s09;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

// M12 §9: audit records that request threads hand to a background flusher. Nobody needs to wait: producers never
// block, and the flusher drains whatever is there on each tick. A ConcurrentLinkedQueue is lock-free and unbounded,
// so this shape fits only when the producers' rate is bounded elsewhere; a queue that must push back on producers
// is a bounded BlockingQueue (§10).
public final class PendingWrites {

    private final ConcurrentLinkedQueue<String> records = new ConcurrentLinkedQueue<>();

    public void add(String record) {
        records.offer(record);
    }

    // Hands every record present when the call runs, plus any added meanwhile, to the sink; returns how many.
    public int drainTo(Consumer<String> sink) {
        int drained = 0;
        String record;
        while ((record = records.poll()) != null) {
            sink.accept(record);
            drained++;
        }
        return drained;
    }

    // isEmpty is cheap; size() would walk every node (O(n), Javadoc) and is only an estimate under concurrent use.
    public boolean isIdle() {
        return records.isEmpty();
    }
}
