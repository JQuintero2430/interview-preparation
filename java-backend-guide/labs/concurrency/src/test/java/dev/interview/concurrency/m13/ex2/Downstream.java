package dev.interview.concurrency.m13.ex2;

import dev.interview.concurrency.m13.s09.InterruptibleFutures;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

// Fake downstream services for Ex13.2: each method returns the future a client would return, completed by a
// "downstream-" thread of the fake's own pool, the way an HTTP client completes its futures on its I/O threads. Every
// future handed out is kept, so a test can ask whether the service cancelled it.
final class Downstream {

    private final ExecutorService io;
    private final List<CompletableFuture<?>> handedOut = new CopyOnWriteArrayList<>();

    Downstream(ExecutorService io) {
        this.io = io;
    }

    <T> CompletableFuture<T> answer(T value) {
        return keep(CompletableFuture.supplyAsync(() -> value, io));
    }

    <T> CompletableFuture<T> fail(RuntimeException failure) {
        return keep(CompletableFuture.supplyAsync(
                () -> {
                    throw failure;
                },
                io));
    }

    // Never answers until released; like most futures, cancelling it does not stop the work.
    <T> CompletableFuture<T> hang(Hold hold, T lateValue) {
        return keep(CompletableFuture.supplyAsync(() -> awaitUninterruptedly(hold, lateValue), io));
    }

    // Never answers until released; cancelling the future interrupts the work (M13 §9's InterruptibleFutures).
    <T> CompletableFuture<T> hangCancelably(Hold hold, T lateValue) {
        return keep(InterruptibleFutures.supplyInterruptibly(() -> hold.await(lateValue), io));
    }

    // Counts down, then waits for the other calls of the page: answers only if all arrived within the bound.
    <T> CompletableFuture<T> rendezvous(CountDownLatch inFlight, Duration bound, T value) {
        return keep(CompletableFuture.supplyAsync(() -> meet(inFlight, bound, value), io));
    }

    static <T> T meet(CountDownLatch inFlight, Duration bound, T value) {
        inFlight.countDown();
        try {
            if (!inFlight.await(bound.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new IllegalStateException("the other calls never arrived: the calls were not concurrent");
            }
            return value;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        }
    }

    List<CompletableFuture<?>> handedOut() {
        return List.copyOf(handedOut);
    }

    private static <T> T awaitUninterruptedly(Hold hold, T lateValue) {
        try {
            return hold.await(lateValue);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        }
    }

    private <T> CompletableFuture<T> keep(CompletableFuture<T> future) {
        handedOut.add(future);
        return future;
    }
}
