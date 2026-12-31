package dev.interview.concurrency.m13.outputs;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

// Q13.02: the same failing task given to submit and to execute on a one-thread pool whose factory installs an
// UncaughtExceptionHandler. submit keeps the exception in the Future; execute lets it end the worker and reach the
// handler, and the pool replaces the worker.
public final class Q13_02 {

    private Q13_02() {}

    public static void main(String[] args) throws Exception {
        CountDownLatch reported = new CountDownLatch(1);
        ThreadFactory factory = Thread.ofPlatform()
                .name("orders-", 1)
                .uncaughtExceptionHandler((thread, error) -> {
                    System.out.println("handler on " + thread.getName() + ": " + error);
                    reported.countDown();
                })
                .factory();

        try (ExecutorService pool = Executors.newFixedThreadPool(1, factory)) {
            Future<?> future = pool.submit(() -> {
                throw new IllegalStateException("from submit");
            });
            try {
                future.get();
            } catch (ExecutionException e) {
                System.out.println("submit: get() threw " + e.getClass().getSimpleName() + ", cause " + e.getCause());
            }
            System.out.println("submit: state " + future.state() + ", next task on " + nextThread(pool));

            pool.execute(() -> {
                throw new IllegalStateException("from execute");
            });
            reported.await(10, TimeUnit.SECONDS); // wait for the handler's line before reading the next thread
            System.out.println("execute: next task on " + nextThread(pool));
        }
    }

    private static String nextThread(ExecutorService pool) throws Exception {
        return pool.submit(() -> Thread.currentThread().getName()).get(10, TimeUnit.SECONDS);
    }
}
