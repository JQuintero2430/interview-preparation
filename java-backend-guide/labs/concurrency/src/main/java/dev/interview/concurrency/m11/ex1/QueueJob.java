package dev.interview.concurrency.m11.ex1;

import java.util.concurrent.BlockingQueue;
import java.util.function.Consumer;

// A job that waits for its input on a BlockingQueue. take() responds to interruption like sleep: it throws
// InterruptedException with the status cleared, and this job lets it propagate.
public record QueueJob(String id, BlockingQueue<String> inbox, Consumer<String> sink) implements Job {

    @Override
    public void execute() throws InterruptedException {
        sink.accept(inbox.take());
    }
}
