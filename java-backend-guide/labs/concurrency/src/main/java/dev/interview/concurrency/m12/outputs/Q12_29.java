package dev.interview.concurrency.m12.outputs;

import dev.interview.concurrency.m12.s11.PartnerApiLimiter;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// Q12.29: the partner-pricing client. The release added parsing of the partner's price into cents. The client gives
// its permit back after a successful call and in its IOException handler, the two paths its tests covered; a price
// the parser rejects ("12.50" instead of "1250") throws NumberFormatException between the acquire and the release,
// and that permit is never returned. Each malformed response costs one permit for the life of the process, until
// none is left and every request waits maxWait and fails. The fix runs the whole call, fetch and parse, inside §11's
// PartnerApiLimiter, which releases in finally on the path that acquired.
public final class Q12_29 {

    private Q12_29() {}

    public record Quote(String sku, long cents) {}

    // The partner's HTTP endpoint; it answers "<sku>:<price in cents>".
    @FunctionalInterface
    public interface PartnerApi {
        String fetch(String sku) throws IOException;
    }

    public interface PricingClient {
        Quote quote(String sku, Duration maxWait) throws Exception;

        int availablePermits();
    }

    static Quote parse(String body) {
        int colon = body.indexOf(':');
        return new Quote(body.substring(0, colon), Long.parseLong(body.substring(colon + 1)));
    }

    // The release: a release on each path someone thought of, none in finally.
    public static final class ReleasedClient implements PricingClient {
        private final Semaphore permits;
        private final PartnerApi api;

        public ReleasedClient(int maxInFlight, PartnerApi api) {
            this.permits = new Semaphore(maxInFlight);
            this.api = api;
        }

        @Override
        public Quote quote(String sku, Duration maxWait) throws Exception {
            if (!permits.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new TimeoutException("no permit within " + maxWait);
            }
            String body;
            try {
                body = api.fetch(sku);
            } catch (IOException e) {
                permits.release();
                throw e;
            }
            Quote quote = parse(body); // new in the release: NumberFormatException skips the release below
            permits.release();
            return quote;
        }

        @Override
        public int availablePermits() {
            return permits.availablePermits();
        }
    }

    // The fix: one release in finally, on the acquired path only, whatever the call throws.
    public static final class FixedClient implements PricingClient {
        private final PartnerApiLimiter limiter;
        private final PartnerApi api;

        public FixedClient(int maxInFlight, PartnerApi api) {
            this.limiter = new PartnerApiLimiter(maxInFlight);
            this.api = api;
        }

        @Override
        public Quote quote(String sku, Duration maxWait) throws Exception {
            return limiter.call(() -> parse(api.fetch(sku)), maxWait);
        }

        @Override
        public int availablePermits() {
            return limiter.availablePermits();
        }
    }
}
