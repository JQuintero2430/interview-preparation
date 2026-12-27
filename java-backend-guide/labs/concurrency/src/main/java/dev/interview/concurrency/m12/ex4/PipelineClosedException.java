package dev.interview.concurrency.m12.ex4;

// Exercise 12.4: thrown by Pipeline.submit after shutdown or shutdownNow, including to a producer that was already
// waiting for space when the pipeline closed. The item was not accepted, so the producer still owns it.
public final class PipelineClosedException extends IllegalStateException {

    public PipelineClosedException(String pipeline) {
        super(pipeline + " is shut down and accepts no more items");
    }
}
