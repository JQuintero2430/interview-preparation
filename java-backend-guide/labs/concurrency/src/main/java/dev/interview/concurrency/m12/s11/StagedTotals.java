package dev.interview.concurrency.m12.s11;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

// M12 §11: a batch job split into shards that must meet at the end of every stage (a day of transactions). Each shard
// thread writes its partial sum, then waits at a CyclicBarrier; the barrier action, run by the last thread to arrive
// before any is released, adds the partials into that stage's total. The barrier then resets for the next stage.
// A shard that fails breaks the barrier and leaves it broken, so the shards already waiting and those still to arrive
// stop at once instead of waiting for a party that will never come; every wait also has a deadline.
public final class StagedTotals {

    @FunctionalInterface
    public interface ShardSum {
        long sum(int stage, int shard);
    }

    private final int stages;
    private final ShardSum work;
    private final long[] partials;
    private final List<Long> totals = new ArrayList<>();
    private final CyclicBarrier barrier;
    private final AtomicReference<Exception> failure = new AtomicReference<>();
    private final long deadline;

    private StagedTotals(int stages, int shards, ShardSum work, Duration bound) {
        this.stages = stages;
        this.work = work;
        this.partials = new long[shards];
        this.barrier = new CyclicBarrier(shards, this::closeStage);
        this.deadline = System.nanoTime() + bound.toNanos();
    }

    // Returns one total per stage, or throws if a shard failed or the bound passed.
    public static List<Long> compute(int stages, int shards, ShardSum work, Duration bound)
            throws InterruptedException {
        return new StagedTotals(stages, shards, work, bound).run(shards);
    }

    private List<Long> run(int shards) throws InterruptedException {
        List<Thread> threads = IntStream.range(0, shards)
                .mapToObj(i -> Thread.ofPlatform().name("shard-" + i).daemon().start(() -> work(i)))
                .toList();
        boolean allEnded = true;
        for (Thread thread : threads) { // join's own result: isAlive() right after it can still read true
            allEnded &= thread.join(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
        }
        if (failure.get() != null) {
            throw new IllegalStateException("a shard failed", failure.get());
        }
        if (!allEnded) {
            throw new IllegalStateException("shards still running when the bound passed");
        }
        return List.copyOf(totals); // join happens-before this read
    }

    private void work(int shard) {
        try {
            for (int stage = 0; stage < stages; stage++) {
                partials[shard] = work.sum(stage, shard);
                barrier.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            }
        } catch (BrokenBarrierException e) {
            // another shard failed first and recorded why; this one just stops
        } catch (Exception e) { // the shard's own work, an interrupt or the deadline
            failure.compareAndSet(null, e);
            breakBarrier();
        }
    }

    // A thread that calls await while interrupted breaks the barrier, and a broken barrier stays broken: every shard
    // waiting now, and every shard that arrives later, gets BrokenBarrierException at once. reset() would break it only
    // for the shards already waiting and leave a fresh barrier at which a late shard waits until the deadline.
    private void breakBarrier() {
        Thread.currentThread().interrupt();
        try {
            barrier.await();
        } catch (InterruptedException | BrokenBarrierException expected) {
            // either way the barrier is broken
        } finally {
            Thread.interrupted(); // clear the flag if await found the barrier already broken
        }
    }

    // Runs in the last shard to arrive, before any shard is released: every partial of this stage is visible.
    private void closeStage() {
        totals.add(Arrays.stream(partials).sum());
    }
}
