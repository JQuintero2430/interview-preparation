package dev.interview.concurrency.m11.ex1;

import java.util.function.LongConsumer;

// A CPU-bound job. Nothing interrupts code that computes, so the loop asks every 1,024 rounds and, when asked to stop,
// throws InterruptedException after Thread.interrupted() has cleared the status (the convention of M11 §4).
public record ChecksumJob(String id, long rounds, LongConsumer result) implements Job {

    private static final long POLL_MASK = 1023;

    @Override
    public void execute() throws InterruptedException {
        long checksum = 17;
        for (long round = 0; round < rounds; round++) {
            if ((round & POLL_MASK) == 0 && Thread.interrupted()) {
                throw new InterruptedException(id + " cancelled after " + round + " rounds");
            }
            checksum = 31 * checksum + (round ^ (round >>> 7));
        }
        result.accept(checksum);
    }
}
