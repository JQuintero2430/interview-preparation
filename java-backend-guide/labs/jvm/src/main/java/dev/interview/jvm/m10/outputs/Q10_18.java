package dev.interview.jvm.m10.outputs;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// Q10.18: a quote service whose request tasks fan out one part per SKU and block until every part is priced.
// Built with one pool for both (the code under review), a burst of requests as large as the pool fills every worker
// with a request that waits for parts queued behind it: every thread is busy, no CPU is used, nothing completes.
// Built with a separate pool for the parts (the fix), the same burst completes.
public final class Q10_18 {

    private Q10_18() {}

    public static final class QuoteService {

        private final ExecutorService requests;
        private final ExecutorService parts;

        public QuoteService(ExecutorService requests, ExecutorService parts) {
            this.requests = requests;
            this.parts = parts;
        }

        public Future<Long> handle(List<String> skus) {
            return requests.submit(() -> quote(skus));
        }

        private long quote(List<String> skus) throws InterruptedException, ExecutionException {
            List<Future<Long>> priced = new ArrayList<>();
            for (String sku : skus) {
                priced.add(parts.submit(() -> price(sku)));
            }
            long total = 0;
            for (Future<Long> part : priced) {
                total += part.get(); // a request worker waits here for a part
            }
            return total;
        }
    }

    static long price(String sku) {
        return 100L * sku.length();
    }

    // A fixed pool with named threads and a visible, unbounded queue (what Executors.newFixedThreadPool builds).
    public static ThreadPoolExecutor pool(String name, int threads) {
        var counter = new AtomicInteger();
        return new ThreadPoolExecutor(
                threads,
                threads,
                0,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                task -> Thread.ofPlatform()
                        .name(name + "-" + counter.incrementAndGet())
                        .daemon()
                        .unstarted(task));
    }
}
