package dev.interview.jvm.m10.s11;

import java.util.Queue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Q10.29: the price-refresh loop as deployed (polls without waiting) and as fixed (parks with a timeout). */
public final class PriceRefreshLoops {

    private PriceRefreshLoops() {}

    public record PriceUpdate(String symbol, long priceCents) {}

    // As deployed: spins on a CPU whenever the queue is empty
    public static void spinning(BooleanSupplier running, Queue<PriceUpdate> updates, Consumer<PriceUpdate> apply) {
        while (running.getAsBoolean()) {
            PriceUpdate update = updates.poll(); // ConcurrentLinkedQueue: returns null at once
            if (update != null) {
                apply.accept(update);
            }
        }
    }

    // Fix: block until there is work, with a timeout so the loop can still see `running` change
    public static void parking(BooleanSupplier running, BlockingQueue<PriceUpdate> updates, Consumer<PriceUpdate> apply)
            throws InterruptedException {
        while (running.getAsBoolean()) {
            PriceUpdate update = updates.poll(1, TimeUnit.SECONDS); // a BlockingQueue: parks while empty
            if (update != null) {
                apply.accept(update);
            }
        }
    }
}
