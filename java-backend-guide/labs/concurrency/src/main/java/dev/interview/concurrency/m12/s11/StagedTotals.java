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
// A shard that fails resets the barrier, which breaks it for the shards already waiting, so nobody waits for a
// party that will never come; every wait also has a deadline.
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
        for (Thread thread : threads) {
            thread.join(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
        }
        if (failure.get() != null) {
            throw new IllegalStateException("a shard failed", failure.get());
        }
        if (threads.stream().anyMatch(Thread::isAlive)) {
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
            barrier.reset(); // breaks the barrier for the shards already waiting
        }
    }

    // Runs in the last shard to arrive, before any shard is released: every partial of this stage is visible.
    private void closeStage() {
        totals.add(Arrays.stream(partials).sum());
    }
}
