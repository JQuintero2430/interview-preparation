package dev.interview.concurrency.m13.s07;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

// Child-JVM main for CommonPoolSettingsTest (M13 §7). The common pool is sized once, when the JVM first touches it, so
// each setting needs its own JVM. Always prints `parallelism=N`; each argument adds one probe:
//   async  - runs CompletableFuture.supplyAsync without an executor and prints the thread and the parallelism after
//   set    - tries commonPool().setParallelism(2)
//   block  - with no spare thread allowed: a common-pool task joins a future that never completes, then another
//            common-pool task takes from an empty queue and is handed an item
public final class CommonPoolSettingsProbe {

    private CommonPoolSettingsProbe() {}

    public static void main(String[] args) throws Exception {
        System.out.println("parallelism=" + ForkJoinPool.getCommonPoolParallelism());
        List<String> probes = List.of(args);
        if (probes.contains("async")) {
            async();
        }
        if (probes.contains("set")) {
            set();
        }
        if (probes.contains("block")) {
            block();
        }
    }

    private static void async() {
        String thread = CompletableFuture.supplyAsync(
                        () -> Thread.currentThread().getName())
                .orTimeout(10, TimeUnit.SECONDS)
                .join();
        System.out.println("asyncThread=" + thread);
        System.out.println("parallelismAfterAsync=" + ForkJoinPool.getCommonPoolParallelism());
    }

    private static void set() {
        try {
            int previous = ForkJoinPool.commonPool().setParallelism(2);
            System.out.println("set=previous " + previous + " now " + ForkJoinPool.getCommonPoolParallelism());
        } catch (UnsupportedOperationException e) {
            System.out.println("set=" + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static void block() throws InterruptedException, TimeoutException {
        CompletableFuture<String> never = new CompletableFuture<>();
        ForkJoinTask<String> joiner = ForkJoinPool.commonPool().submit(never::join);
        System.out.println("join=" + outcome(joiner));

        LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>();
        AtomicReference<Thread> takerThread = new AtomicReference<>();
        ForkJoinTask<String> taker = ForkJoinPool.commonPool().submit(() -> {
            takerThread.set(Thread.currentThread());
            return queue.take();
        });
        awaitWaiting(takerThread);
        queue.add("item");
        System.out.println("take=" + outcome(taker));
    }

    // Bounded: the taker must reach take() and park there (WAITING) within 10 s.
    private static void awaitWaiting(AtomicReference<Thread> thread) throws TimeoutException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (thread.get() == null || thread.get().getState() != Thread.State.WAITING) {
            if (System.nanoTime() - deadline > 0) {
                throw new TimeoutException("the taker never parked in take()");
            }
            Thread.onSpinWait();
        }
    }

    private static String outcome(ForkJoinTask<String> task) throws InterruptedException, TimeoutException {
        try {
            return task.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable root = e;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            return root.getClass().getSimpleName() + ": " + root.getMessage();
        }
    }
}
