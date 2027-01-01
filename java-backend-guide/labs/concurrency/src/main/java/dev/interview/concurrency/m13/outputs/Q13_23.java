package dev.interview.concurrency.m13.outputs;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// Q13.23 (production scenario): an account page that needs three downstream answers. loadSequentially is the
// incident: each call waits for the previous one, so the page takes the sum of the three latencies. DashboardService
// is the fix: the three calls start at once on a dedicated, bounded executor; the two optional answers fall back
// when their own deadline passes, when they fail or when the executor sheds them; the required profile has no
// fallback, and the whole page has a total deadline. Q13OutputsTest asserts each behavior with latches, not timings.
public final class Q13_23 {

    private Q13_23() {}

    // A blocking client call. Real clients also get their own connect and read timeouts (M13 §9, §12).
    @FunctionalInterface
    public interface Call {
        String fetch() throws Exception;
    }

    public record Downstreams(Call profile, Call orders, Call recommendations) {}

    public record Budget(Duration perCall, Duration total) {}

    public record Dashboard(String profile, String orders, String recommendations) {}

    // Before: three calls, one after another.
    public static Dashboard loadSequentially(Downstreams downstreams) throws Exception {
        String profile = downstreams.profile().fetch();
        String orders = downstreams.orders().fetch();
        String recommendations = downstreams.recommendations().fetch();
        return new Dashboard(profile, orders, recommendations);
    }

    // The executor for the page's downstream calls: a fixed number of threads and no queue, so a burst beyond the
    // threads is rejected at once (and falls back) instead of waiting behind calls that are already slow.
    public static ThreadPoolExecutor dashboardCalls(int threads) {
        return new ThreadPoolExecutor(
                threads,
                threads,
                30,
                TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                Thread.ofPlatform().name("dashboard-calls-", 1).factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    public static final class DashboardService {

        static final String NO_ORDERS = "orders unavailable";
        static final String NO_RECOMMENDATIONS = "no recommendations";

        private final Downstreams downstreams;
        private final Executor executor;
        private final Budget budget;

        public DashboardService(Downstreams downstreams, Executor executor, Budget budget) {
            this.downstreams = Objects.requireNonNull(downstreams);
            this.executor = Objects.requireNonNull(executor);
            this.budget = Objects.requireNonNull(budget);
        }

        // After: start all three, give the optional ones a fallback, bound the whole page.
        public CompletableFuture<Dashboard> load() {
            CompletableFuture<String> profile = start(downstreams.profile());
            CompletableFuture<String> orders = optional(start(downstreams.orders()), NO_ORDERS);
            CompletableFuture<String> recommendations =
                    optional(start(downstreams.recommendations()), NO_RECOMMENDATIONS);
            return profile.thenCombine(orders, Partial::new)
                    .thenCombine(recommendations, (partial, recs) -> partial.with(recs))
                    .orTimeout(budget.total().toNanos(), TimeUnit.NANOSECONDS);
        }

        private CompletableFuture<String> start(Call call) {
            try {
                return CompletableFuture.supplyAsync(() -> fetch(call), executor);
            } catch (RejectedExecutionException shed) {
                return CompletableFuture.failedFuture(shed);
            }
        }

        private CompletableFuture<String> optional(CompletableFuture<String> answer, String fallback) {
            return answer.completeOnTimeout(fallback, budget.perCall().toNanos(), TimeUnit.NANOSECONDS)
                    .exceptionally(failure -> fallback);
        }

        private static String fetch(Call call) {
            try {
                return call.fetch();
            } catch (RuntimeException e) {
                throw e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CompletionException(e);
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }

        private record Partial(String profile, String orders) {
            Dashboard with(String recommendations) {
                return new Dashboard(profile, orders, recommendations);
            }
        }
    }
}
