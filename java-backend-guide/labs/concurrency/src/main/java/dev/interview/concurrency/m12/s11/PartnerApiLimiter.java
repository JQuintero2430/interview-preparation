package dev.interview.concurrency.m12.s11;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// M12 §11: at most maxInFlight concurrent calls to a partner API that allows only that many. A caller waits at most
// maxWait for a permit, then fails fast instead of piling up. The permit is released in finally, and only on the path
// where tryAcquire returned true, so neither an exception from the call nor a timeout can leak or over-release one.
// Fair, so a caller that has waited longest is served first (the Semaphore Javadoc's advice for resource access).
public final class PartnerApiLimiter {

    private final Semaphore permits;

    public PartnerApiLimiter(int maxInFlight) {
        this.permits = new Semaphore(maxInFlight, true);
    }

    public <T> T call(Callable<T> request, Duration maxWait) throws Exception {
        if (!permits.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
            throw new TimeoutException("no permit within " + maxWait);
        }
        try {
            return request.call();
        } finally {
            permits.release();
        }
    }

    public int availablePermits() {
        return permits.availablePermits();
    }
}
