package dev.interview.jvm.m10.s09;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// Child main: a real OutOfMemoryError ("Java heap space": one request larger than the heap) inside pool threads.
// "submit": a report task fails, then the same pool runs the next task. "scheduled": a periodic job (every 20 ms)
// fails on its third run and is never run again, however long main waits after the failure. Nothing is caught by the
// program; every report line is printed by main after it looks at the futures, so any other line about the error
// comes from the JVM.
public final class PoolOomProbe {

    private static final List<Object> KEPT = new ArrayList<>();

    private PoolOomProbe() {}

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "submit" -> submit();
            case "scheduled" -> scheduled();
            default -> throw new IllegalArgumentException(args[0]);
        }
    }

    private static void submit() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1);
        Future<?> report = pool.submit(PoolOomProbe::allocateMoreThanTheHeap);
        System.out.println("report failed with: " + causeOf(report));
        System.out.println("next task: " + pool.submit(() -> "ok").get());
        pool.shutdown();
    }

    private static void scheduled() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        AtomicInteger runs = new AtomicInteger();
        Future<?> job = scheduler.scheduleAtFixedRate(
                () -> {
                    if (runs.incrementAndGet() == 3) {
                        allocateMoreThanTheHeap();
                    }
                },
                0,
                20,
                TimeUnit.MILLISECONDS);
        String cause = causeOf(job); // blocks until the third run has failed
        // A negative check: nothing signals "no further run", so the only evidence is a bounded wait of ten more
        // periods (200 ms) after which the run count must still be 3. Not synchronization: no result depends on it.
        Thread.sleep(200);
        System.out.println("job failed with: " + cause);
        System.out.println("job done: " + job.isDone());
        System.out.println("runs: " + runs.get());
        scheduler.shutdown();
    }

    private static void allocateMoreThanTheHeap() {
        KEPT.add(
                new byte
                        [(int) Math.min(
                                Integer.MAX_VALUE - 8, 2 * Runtime.getRuntime().maxMemory())]);
    }

    private static String causeOf(Future<?> future) throws InterruptedException {
        try {
            future.get();
            return "nothing";
        } catch (ExecutionException e) {
            return e.getCause().toString();
        }
    }
}
