package dev.interview.concurrency.m12.ex4;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

// Exercise 12.4 tests: one producer on its own daemon thread. The body adds every item the pipeline accepted to the
// list it is given; join waits within a bound and returns that list together with whatever the body threw. The list
// is written only by the producer thread and read after join, which orders the two (11 §4).
final class Producer {

    @FunctionalInterface
    interface Body {
        void run(List<Integer> accepted) throws Exception;
    }

    record Outcome(List<Integer> accepted, Throwable failure) {}

    private final Thread thread;
    private final List<Integer> accepted = new ArrayList<>();
    private final AtomicReference<Throwable> failure = new AtomicReference<>();

    private Producer(String name, Body body) {
        this.thread = Threads.startDaemon(name, () -> runBody(body));
    }

    static Producer start(String name, Body body) {
        return new Producer(name, body);
    }

    Thread thread() {
        return thread;
    }

    Outcome join(Duration bound) throws InterruptedException {
        assertThat(thread.join(bound)).as("%s ended", thread.getName()).isTrue();
        return new Outcome(List.copyOf(accepted), failure.get());
    }

    private void runBody(Body body) {
        try {
            body.run(accepted);
        } catch (Throwable e) {
            failure.set(e);
        }
    }
}
