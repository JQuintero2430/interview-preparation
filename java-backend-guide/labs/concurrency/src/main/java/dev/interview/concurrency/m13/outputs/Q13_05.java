package dev.interview.concurrency.m13.outputs;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// Q13.05: cancel(true) on a running task that swallows InterruptedException. The Future reports cancelled at once;
// the task keeps its thread until it decides to return, and its result is thrown away.
public final class Q13_05 {

    private Q13_05() {}

    public static void main(String[] args) throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicInteger interrupts = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(
                1, Thread.ofPlatform().name("worker-", 1).factory())) {
            Future<String> future = pool.submit(() -> {
                started.countDown();
                while (release.getCount() > 0) {
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        interrupts.incrementAndGet(); // swallowed: the task goes back to waiting
                        interrupted.countDown();
                    }
                }
                finished.countDown();
                return "late result";
            });
            started.await(10, TimeUnit.SECONDS);

            System.out.println("cancel(true) returned " + future.cancel(true));
            interrupted.await(10, TimeUnit.SECONDS);
            System.out.println(
                    "isCancelled=" + future.isCancelled() + " isDone=" + future.isDone() + " state=" + future.state());
            System.out.println(
                    "task still running: " + (finished.getCount() > 0) + ", interrupts seen: " + interrupts.get());
            try {
                future.get();
            } catch (CancellationException e) {
                System.out.println("get() threw " + e);
            }
            System.out.println("cancel(true) again returned " + future.cancel(true));

            release.countDown();
            finished.await(10, TimeUnit.SECONDS);
            System.out.println("after the task returned: state=" + future.state());
            Future<String> next = pool.submit(() -> Thread.currentThread().getName() + ", interrupted="
                    + Thread.currentThread().isInterrupted());
            System.out.println("next task on " + next.get(10, TimeUnit.SECONDS));
        }
    }
}
