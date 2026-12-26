package dev.interview.concurrency.m12.ex2;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import java.time.Duration;
import java.util.concurrent.Semaphore;

// Exercise 12.2's solution: at most maxInFlight calls to the downstream run at once (a semaphore bulkhead, M12 §11).
// A caller waits at most its timeout for a permit and is then rejected without calling anything. The permit is a
// Permit object closed by try-with-resources, so every exit after a successful acquire returns it, and a second close,
// from the caller or from another thread, returns nothing more. Each attempt is counted once in CallMetrics.
public final class LimitedClient<T> {

    private final Downstream<T> downstream;
    private final Semaphore permits;
    private final int maxInFlight;
    private final CallMetrics metrics = new CallMetrics();

    public LimitedClient(Downstream<T> downstream, int maxInFlight, Fairness fairness) {
        if (maxInFlight <= 0) {
            throw new IllegalArgumentException("maxInFlight must be positive: " + maxInFlight);
        }
        this.downstream = downstream;
        this.maxInFlight = maxInFlight;
        this.permits = new Semaphore(maxInFlight, fairness.fair());
    }

    // Calls the downstream under a permit. RejectedCallException: no permit within the timeout, nothing was called.
    // DownstreamException: the downstream threw. InterruptedException: interrupted while waiting (nothing was called)
    // or the downstream itself was interrupted. In every case no permit is kept.
    public T call(String request, Duration timeout)
            throws RejectedCallException, DownstreamException, InterruptedException {
        try (Permit permit = acquire(timeout)) {
            return send(request);
        }
    }

    // For a caller that must hold the permit across several steps (a call and then reading a streamed body). The
    // caller closes the permit; closing it more than once is harmless. Only the rejections are counted here.
    public Permit acquire(Duration timeout) throws RejectedCallException, InterruptedException {
        long start = System.nanoTime();
        boolean acquired;
        try {
            acquired = permits.tryAcquire(timeout.toNanos(), NANOSECONDS);
        } catch (InterruptedException e) {
            metrics.rejected(); // interrupted while waiting: never called, and no permit to give back
            throw e;
        }
        if (!acquired) {
            metrics.rejected();
            throw new RejectedCallException(timeout, Duration.ofNanos(System.nanoTime() - start));
        }
        return new Permit(permits);
    }

    public int availablePermits() {
        return permits.availablePermits();
    }

    public int maxInFlight() {
        return maxInFlight;
    }

    public boolean isFair() {
        return permits.isFair();
    }

    public CallMetrics metrics() {
        return metrics;
    }

    private T send(String request) throws DownstreamException, InterruptedException {
        try {
            T response = downstream.send(request);
            metrics.succeeded();
            return response;
        } catch (InterruptedException e) {
            metrics.failed();
            throw e;
        } catch (Exception e) {
            metrics.failed();
            throw new DownstreamException(request, e);
        }
    }
}
