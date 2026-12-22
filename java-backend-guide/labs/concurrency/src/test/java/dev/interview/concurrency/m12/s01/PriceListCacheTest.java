package dev.interview.concurrency.m12.s01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §1 Production scenario: lock() makes every refresher wait for the slow fetch; tryLock(timeout) lets it give
// up and serve the stale list.
class PriceListCacheTest {

    private static final PriceList V1 = new PriceList(1, Map.of("SKU-1", 1_000L));
    private static final PriceList V2 = new PriceList(2, Map.of("SKU-1", 1_100L));

    @Test
    @DisplayName("M12 §1 · with lock(), a second refresher parks until the slow fetch ends, then reuses its result")
    void blockingCacheMakesCallersWait() throws InterruptedException {
        SlowSource source = new SlowSource(V2);
        BlockingPriceListCache cache = new BlockingPriceListCache(source, V1);
        AtomicReference<PriceList> second = new AtomicReference<>();

        Thread first = Threads.startDaemon("first", cache::refresh);
        source.awaitFetching();
        Thread waiter = Threads.startDaemon("second", () -> second.set(cache.refresh()));
        try {
            ThreadStates.awaitState(waiter, Thread.State.WAITING); // parked behind the fetch, no way out
            assertThat(LockSupport.getBlocker(waiter)).isNotNull();
            assertThat(cache.current()).isEqualTo(V1); // plain reads are not blocked: the field is volatile
        } finally {
            source.release();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, first, waiter);

        assertThat(second).hasValue(V2);
        assertThat(source.fetches()).isEqualTo(1);
    }

    @Test
    @DisplayName(
            "M12 §1 · with tryLock(timeout), a second refresher gives up within the bound and serves the stale list")
    void tolerantCacheServesStale() throws InterruptedException {
        SlowSource source = new SlowSource(V2);
        PriceListCache cache = new PriceListCache(source, V1, Duration.ofMillis(100));
        AtomicReference<PriceList> second = new AtomicReference<>();

        Thread first = Threads.startDaemon("first", () -> refreshQuietly(cache));
        source.awaitFetching();
        try {
            Thread waiter = Threads.startDaemon("second", () -> second.set(refreshQuietly(cache)));
            Threads.joinAll(Duration.ofSeconds(5), waiter); // returns while the fetch is still running

            assertThat(second).hasValue(V1);
            assertThat(first.isAlive()).isTrue();
        } finally {
            source.release();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, first);

        assertThat(cache.current()).isEqualTo(V2);
        assertThat(source.fetches()).isEqualTo(1);
    }

    @Test
    @DisplayName("M12 §1 · a fetch that throws still releases the lock through finally")
    void failedFetchReleasesTheLock() throws InterruptedException {
        AtomicInteger calls = new AtomicInteger();
        PriceListSource flaky = () -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("pricing service unavailable");
            }
            return V2;
        };
        PriceListCache cache = new PriceListCache(flaky, V1, Duration.ofMillis(100));

        assertThatThrownBy(cache::refresh).isInstanceOf(IllegalStateException.class);
        AtomicReference<PriceList> fromOtherThread = new AtomicReference<>();
        Thread other = Threads.startDaemon("other", () -> fromOtherThread.set(refreshQuietly(cache)));
        Threads.joinAll(Threads.DEFAULT_BOUND, other);

        assertThat(fromOtherThread).hasValue(V2); // another thread got the lock: the failed refresh released it
        assertThat(calls).hasValue(2);
    }

    private static PriceList refreshQuietly(PriceListCache cache) {
        try {
            return cache.refresh();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    // A source whose fetch blocks until the test releases it, and that counts its fetches.
    private static final class SlowSource implements PriceListSource {

        private final PriceList next;
        private final CountDownLatch fetching = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private final AtomicInteger fetches = new AtomicInteger();

        SlowSource(PriceList next) {
            this.next = next;
        }

        @Override
        public PriceList fetch() {
            fetches.incrementAndGet();
            fetching.countDown();
            try {
                released.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return next;
        }

        void awaitFetching() throws InterruptedException {
            assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();
        }

        void release() {
            released.countDown();
        }

        int fetches() {
            return fetches.get();
        }
    }
}
