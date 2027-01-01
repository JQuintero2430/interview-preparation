package dev.interview.concurrency.m13.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.s04.SheddingPolicy;
import dev.interview.concurrency.m13.s10.AsyncConfig;
import dev.interview.concurrency.m13.s10.ThreadLog;
import dev.interview.concurrency.m13.s11.MdcTaskDecorator;
import dev.interview.concurrency.m13.s11.RequestTenant;
import dev.interview.concurrency.m13.s11.Seen;
import dev.interview.concurrency.m13.s11.TenantTaskDecorator;
import dev.interview.concurrency.m13.s12.ThreadsByPool;
import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import dev.interview.testsupport.ChildJvm;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

// Claims of the M13 question bank (Q13.01 to Q13.28). Output questions run their Q13_mm main in a child JVM, so the
// output is that of a real program, with standard error merged into it: a stack trace printed by the JVM's default
// handling would appear among the lines and fail the exact assertion.
class Q13OutputsTest {

    @Test
    @DisplayName(
            "Q13.02 · submit keeps the exception in the Future; execute sends it to the handler and replaces the worker")
    void q13_02() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_02.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "submit: get() threw ExecutionException, cause java.lang.IllegalStateException: from submit",
                        "submit: state FAILED, next task on orders-1",
                        "handler on orders-1: java.lang.IllegalStateException: from execute",
                        "execute: next task on orders-2");
    }

    @RepeatedTest(3)
    @DisplayName("Q13.05 · cancel(true) on a task that ignores interruption: cancelled at once, the task runs on")
    void q13_05() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_05.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "cancel(true) returned true",
                        "isCancelled=true isDone=true state=CANCELLED",
                        "task still running: true, interrupts seen: 1",
                        "get() threw java.util.concurrent.CancellationException",
                        "cancel(true) again returned false",
                        "after the task returned: state=CANCELLED",
                        "next task on worker-1, interrupted=false");
    }

    @RepeatedTest(3)
    @DisplayName("Q13.07 · core 2, max 4, queue 2: threads, then queue, then threads to max, then the 7th is rejected")
    void q13_07() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_07.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "task 1: threads=1 queued=0",
                        "task 2: threads=2 queued=0",
                        "task 3: threads=2 queued=1",
                        "task 4: threads=2 queued=2",
                        "task 5: threads=3 queued=2",
                        "task 6: threads=4 queued=2",
                        "task 7: rejected [Running, pool size = 4, active threads = 4, queued tasks = 2, completed"
                                + " tasks = 0]",
                        "running: task 1 on bounded-1, task 2 on bounded-2, task 5 on bounded-3, task 6 on bounded-4",
                        "after shutdown: completed=6 largest=4");
    }

    @Test
    @DisplayName("Q13.03 · unconfigurableExecutorService and newSingleThreadScheduledExecutor hide the pool class")
    void q13_03_wrappersHideThePool() throws Exception {
        ThreadPoolExecutor inner = (ThreadPoolExecutor) Executors.newFixedThreadPool(2);
        ExecutorService wrapped = Executors.unconfigurableExecutorService(inner);
        ScheduledExecutorService single = Executors.newSingleThreadScheduledExecutor();
        ScheduledExecutorService scheduled = Executors.newScheduledThreadPool(1);
        try {
            assertThat(wrapped).isNotInstanceOf(ThreadPoolExecutor.class);
            assertThat(single).isNotInstanceOf(ScheduledThreadPoolExecutor.class);
            assertThat(scheduled).isInstanceOf(ScheduledThreadPoolExecutor.class);
            assertThat(wrapped.submit(() -> "ran").get(10, TimeUnit.SECONDS)).isEqualTo("ran");
            wrapped.shutdown(); // the wrapper forwards the lifecycle to the pool it hides
            assertThat(inner.isShutdown()).isTrue();
        } finally {
            Pools.shutdownAndAwait(inner);
            Pools.shutdownAndAwait(single);
            Pools.shutdownAndAwait(scheduled);
        }
    }

    @Test
    @DisplayName("Q13.04 · awaitTermination without a prior shutdown waits out its timeout and returns false")
    void q13_04_awaitTerminationWithoutShutdown() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1);
        try {
            pool.submit(() -> "done").get(10, TimeUnit.SECONDS);

            assertThat(pool.awaitTermination(100, TimeUnit.MILLISECONDS)).isFalse();
            assertThat(pool.isShutdown()).isFalse();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(20)
    @DisplayName("Q13.06 · below core, execute starts a new thread even though an existing worker is idle")
    void q13_06_belowCoreStartsAThreadEvenWhenOneIsIdle() throws Exception {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(3, 3, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
        try {
            pool.submit(() -> "first").get(10, TimeUnit.SECONDS); // the only worker is now idle (or about to be)
            assertThat(pool.getPoolSize()).isEqualTo(1);

            pool.submit(() -> "second").get(10, TimeUnit.SECONDS);

            assertThat(pool.getPoolSize()).isEqualTo(2);
            assertThat(pool.getLargestPoolSize()).isEqualTo(2);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(3)
    @DisplayName("Q13.08 · core 1, max 50 and an unbounded queue: one task runs, the other nine wait in the queue")
    void q13_08_reviewedPoolRunsOneTaskAtATime() throws Exception {
        ThreadPoolExecutor pool = Q13_08.reportPool();
        List<BlockingTask> tasks = blockingTasks(pool, 10);
        try {
            tasks.getFirst().awaitStarted();

            assertThat(pool.getPoolSize()).isEqualTo(1);
            assertThat(pool.getLargestPoolSize()).isEqualTo(1);
            assertThat(pool.getActiveCount()).isEqualTo(1);
            assertThat(pool.getQueue()).hasSize(9);
            assertThat(tasks.subList(1, 10)).noneMatch(BlockingTask::hasStarted);
        } finally {
            tasks.getFirst().release(); // the tasks share one latch
            Pools.shutdownAndAwait(pool);
        }
        assertThat(pool.getCompletedTaskCount()).isEqualTo(10);
        assertThat(pool.getLargestPoolSize()).isEqualTo(1);
    }

    @RepeatedTest(3)
    @DisplayName("Q13.08 · fix 1: core = max = 10 with a bounded queue runs the same burst on 10 threads at once")
    void q13_08_fixedPoolRunsTheBurstInParallel() throws Exception {
        ThreadPoolExecutor pool = Q13_08.fixedReportPool(10, 100);
        List<BlockingTask> tasks = blockingTasks(pool, 10);
        try {
            for (BlockingTask task : tasks) {
                task.awaitStarted();
            }

            assertThat(pool.getPoolSize()).isEqualTo(10);
            assertThat(pool.getQueue()).isEmpty();
            assertThat(pool.getQueue().remainingCapacity()).isEqualTo(100);
            assertThat(pool.allowsCoreThreadTimeOut()).isTrue();
            assertThat(pool.getRejectedExecutionHandler()).isInstanceOf(ThreadPoolExecutor.AbortPolicy.class);
        } finally {
            tasks.getFirst().release();
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(3)
    @DisplayName("Q13.08 · fix 2: core 1, max 50, queue 4: the burst fills the queue first, then grows to 6 threads")
    void q13_08_burstPoolGrowsOnceItsQueueIsFull() throws Exception {
        ThreadPoolExecutor pool = Q13_08.burstReportPool(1, 50, 4);
        List<BlockingTask> tasks = blockingTasks(pool, 10);
        try {
            List<BlockingTask> running = new ArrayList<>(tasks.subList(5, 10));
            running.addFirst(tasks.getFirst());
            for (BlockingTask task : running) {
                task.awaitStarted();
            }

            assertThat(pool.getPoolSize()).isEqualTo(6);
            assertThat(pool.getQueue()).hasSize(4);
            assertThat(tasks.subList(1, 5)).noneMatch(BlockingTask::hasStarted); // queued earlier, still waiting
        } finally {
            tasks.getFirst().release();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(pool.getCompletedTaskCount()).isEqualTo(10);
    }

    @Test
    @DisplayName("Q13.11 · a cached pool starts one thread per blocked call: 200 calls, 200 partner-calls threads")
    void q13_11_cachedPoolGrowsWithTheBlockedCalls() throws Exception {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) Q13_11.partnerCallsBefore();
        List<BlockingTask> calls = blockingTasks(pool, 200);
        try {
            for (BlockingTask call : calls) {
                call.awaitStarted();
            }

            assertThat(pool.getPoolSize()).isEqualTo(200);
            assertThat(pool.getLargestPoolSize()).isEqualTo(200);
            assertThat(pool.getQueue()).isEmpty();
            ThreadMXBean threads = ManagementFactory.getThreadMXBean();
            assertThat(threads.getThreadCount()).isGreaterThanOrEqualTo(200);
            Map<String, Long> groups = ThreadsByPool.group(threads.dumpAllThreads(false, false));
            assertThat(groups)
                    .containsEntry("partner-calls · TIMED_WAITING · java.util.concurrent.CountDownLatch.await", 200L);
        } finally {
            calls.getFirst().release();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("Q13.11 · the bounded replacement: 20 threads, 50 queued, the other 130 calls shed and counted")
    void q13_11_boundedPoolHoldsItsSizeAndSheds() throws Exception {
        SheddingPolicy shed = new SheddingPolicy();
        ThreadPoolExecutor pool = Q13_11.partnerCallsAfter(20, 50, shed);
        List<BlockingTask> calls = blockingTasks(pool, 200);
        try {
            for (BlockingTask call : calls.subList(0, 20)) {
                call.awaitStarted();
            }

            assertThat(pool.getPoolSize()).isEqualTo(20);
            assertThat(pool.getLargestPoolSize()).isEqualTo(20);
            assertThat(pool.getQueue()).hasSize(50);
            assertThat(shed.shedCount()).isEqualTo(130);
        } finally {
            calls.getFirst().release();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(pool.getCompletedTaskCount()).isEqualTo(70);
    }

    @RepeatedTest(3)
    @DisplayName("Q13.20 · non-async stages run on the caller or the completing thread; async ones on their executor")
    void q13_20() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_20.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).hasSize(6);
        assertThat(result.lines().subList(0, 4))
                .containsExactly(
                        "1 thenApply on a completed future: main",
                        "2 thenApply, then complete() from another thread: completer",
                        "3 thenApply on a running supplyAsync: pricing-1",
                        "4 thenApply on the same future after join(): main");
        assertThat(result.lines().get(4))
                .startsWith("5 thenApplyAsync without an executor: ForkJoinPool.commonPool-worker-");
        assertThat(result.lines().get(5)).isEqualTo("6 thenApplyAsync with the pricing executor: pricing-1");
    }

    @RepeatedTest(3)
    @DisplayName("Q13.21 · a failure skips thenApply and reaches whenComplete, exceptionally, handle, join and get")
    void q13_21() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_21.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "recovered.join() = -1, thenApply ran 0 times",
                        "whenComplete saw value=null, failure=CompletionException caused by"
                                + " java.lang.IllegalStateException: pricing down; its own future failed: true",
                        "exceptionally saw CompletionException caused by java.lang.IllegalStateException: pricing down",
                        "handle saw value=null, failure=CompletionException caused by java.lang.IllegalStateException:"
                                + " pricing down",
                        "join() threw CompletionException caused by java.lang.IllegalStateException: pricing down",
                        "get() threw ExecutionException caused by java.lang.IllegalStateException: pricing down",
                        "exceptionNow() returned java.lang.IllegalStateException: pricing down",
                        "on the failed future itself, exceptionally saw java.lang.IllegalArgumentException: unknown sku",
                        "one stage later, exceptionally saw CompletionException caused by"
                                + " java.lang.IllegalArgumentException: unknown sku");
    }

    @Test
    @DisplayName("Q13.23 · before: the sequential page never has more than one downstream call in flight")
    void q13_23_sequentialCallsNeverOverlap() throws Exception {
        CallTracker tracker = new CallTracker();

        Q13_23.Dashboard page = Q13_23.loadSequentially(new Q13_23.Downstreams(
                tracker.answering("profile"), tracker.answering("orders"), tracker.answering("recs")));

        assertThat(page).isEqualTo(new Q13_23.Dashboard("profile", "orders", "recs"));
        assertThat(tracker.maxInFlight()).isEqualTo(1);
        assertThat(tracker.threads()).containsOnly(Thread.currentThread().getName());
    }

    @RepeatedTest(3)
    @DisplayName("Q13.23 · after: the three calls are in flight at once on dashboard-calls threads and the page"
            + " combines them")
    void q13_23_parallelCallsOverlap() throws Exception {
        ThreadPoolExecutor pool = Q13_23.dashboardCalls(3);
        CallTracker tracker = new CallTracker();
        CountDownLatch allThree = new CountDownLatch(3);
        try {
            Q13_23.DashboardService service = new Q13_23.DashboardService(
                    new Q13_23.Downstreams(
                            tracker.meeting(allThree, "profile"),
                            tracker.meeting(allThree, "orders"),
                            tracker.meeting(allThree, "recs")),
                    pool,
                    new Q13_23.Budget(Duration.ofSeconds(5), Duration.ofSeconds(8)));

            Q13_23.Dashboard page = service.load().get(10, TimeUnit.SECONDS);

            assertThat(page).isEqualTo(new Q13_23.Dashboard("profile", "orders", "recs"));
            assertThat(tracker.maxInFlight()).isEqualTo(3);
            assertThat(tracker.threads()).hasSize(3).allMatch(name -> name.startsWith("dashboard-calls-"));
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(3)
    @DisplayName("Q13.23 · a recommendations call that hangs falls back at its per-call deadline while the call"
            + " still holds its thread")
    void q13_23_hangingOptionalCallFallsBack() throws Exception {
        ThreadPoolExecutor pool = Q13_23.dashboardCalls(3);
        CallTracker tracker = new CallTracker();
        CountDownLatch partner = new CountDownLatch(1);
        try {
            Q13_23.DashboardService service = new Q13_23.DashboardService(
                    new Q13_23.Downstreams(
                            tracker.answering("profile"),
                            tracker.answering("orders"),
                            tracker.blockedUntil(partner, "recs")),
                    pool,
                    new Q13_23.Budget(Duration.ofMillis(200), Duration.ofSeconds(2)));

            Q13_23.Dashboard page = service.load().get(5, TimeUnit.SECONDS);

            assertThat(page).isEqualTo(new Q13_23.Dashboard("profile", "orders", "no recommendations"));
            assertThat(tracker.inFlight()).isEqualTo(1);
        } finally {
            partner.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("Q13.23 · a failing optional call falls back; a failing required profile fails the page")
    void q13_23_failuresByImportance() throws Exception {
        ThreadPoolExecutor pool = Q13_23.dashboardCalls(3);
        CallTracker tracker = new CallTracker();
        Q13_23.Budget budget = new Q13_23.Budget(Duration.ofSeconds(1), Duration.ofSeconds(2));
        try {
            Q13_23.DashboardService ordersDown = new Q13_23.DashboardService(
                    new Q13_23.Downstreams(
                            tracker.answering("profile"),
                            tracker.failing(new java.io.IOException("orders 503")),
                            tracker.answering("recs")),
                    pool,
                    budget);
            Q13_23.DashboardService profileDown = new Q13_23.DashboardService(
                    new Q13_23.Downstreams(
                            tracker.failing(new java.io.IOException("profile 503")),
                            tracker.answering("orders"),
                            tracker.answering("recs")),
                    pool,
                    budget);

            assertThat(ordersDown.load().get(5, TimeUnit.SECONDS))
                    .isEqualTo(new Q13_23.Dashboard("profile", "orders unavailable", "recs"));
            assertThatThrownBy(() -> profileDown.load().get(5, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOf(java.io.IOException.class)
                    .hasMessage("profile 503");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(3)
    @DisplayName("Q13.23 · a hanging required profile fails the page with TimeoutException at the total deadline")
    void q13_23_totalDeadline() throws Exception {
        ThreadPoolExecutor pool = Q13_23.dashboardCalls(3);
        CallTracker tracker = new CallTracker();
        CountDownLatch profileService = new CountDownLatch(1);
        try {
            Q13_23.DashboardService service = new Q13_23.DashboardService(
                    new Q13_23.Downstreams(
                            tracker.blockedUntil(profileService, "profile"),
                            tracker.answering("orders"),
                            tracker.answering("recs")),
                    pool,
                    new Q13_23.Budget(Duration.ofMillis(200), Duration.ofMillis(300)));

            assertThatThrownBy(() -> service.load().get(5, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOf(TimeoutException.class);
        } finally {
            profileService.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(3)
    @DisplayName("Q13.23 · a full executor rejects the third call at once; it never runs and its answer falls back")
    void q13_23_fullExecutorSheds() throws Exception {
        ThreadPoolExecutor pool = Q13_23.dashboardCalls(2);
        CallTracker tracker = new CallTracker();
        CountDownLatch downstreams = new CountDownLatch(1);
        try {
            Q13_23.DashboardService service = new Q13_23.DashboardService(
                    new Q13_23.Downstreams(
                            tracker.blockedUntil(downstreams, "profile"),
                            tracker.blockedUntil(downstreams, "orders"),
                            tracker.answering("recs")),
                    pool,
                    new Q13_23.Budget(Duration.ofSeconds(5), Duration.ofSeconds(8)));

            CompletableFuture<Q13_23.Dashboard> page = service.load();
            downstreams.countDown();

            assertThat(page.get(10, TimeUnit.SECONDS))
                    .isEqualTo(new Q13_23.Dashboard("profile", "orders", "no recommendations"));
            assertThat(tracker.calls()).isEqualTo(2);
            assertThat(pool.getLargestPoolSize()).isEqualTo(2);
        } finally {
            downstreams.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("Q13.25 · before: placeOrder calls its own @Async sendInvoice, which runs on the request thread")
    void q13_25_selfInvocationRunsOnTheCaller() {
        ThreadLog mailThreads = new ThreadLog();
        CountDownLatch mailServerUp = new CountDownLatch(0);
        SPRING_ASYNC
                .withUserConfiguration(AsyncConfig.class)
                .withBean(Q13_25InvoiceService.class, () -> new Q13_25InvoiceService(mailThreads, mailServerUp))
                .run(context -> {
                    Q13_25InvoiceService invoices = context.getBean(Q13_25InvoiceService.class);

                    assertThat(invoices.placeOrder("order-1")).isEqualTo("placed order-1");
                    assertThat(AopUtils.isAopProxy(invoices)).isTrue();
                    assertThat(mailThreads.threads())
                            .containsExactly(Thread.currentThread().getName());
                });
    }

    @Test
    @DisplayName("Q13.25 · join right after the @Async call keeps the request thread waiting until the mail is sent")
    void q13_25_joinAfterTheCallBlocksTheCaller() {
        ThreadLog mailThreads = new ThreadLog();
        CountDownLatch mailServer = new CountDownLatch(1);
        mailContext(mailThreads, mailServer).run(context -> {
            Q13_25OrderService orders = context.getBean(Q13_25OrderService.class);
            ExecutorService requests = Executors.newSingleThreadExecutor(
                    Thread.ofPlatform().name("request-", 1).factory());
            try {
                java.util.concurrent.Future<String> request =
                        requests.submit(() -> orders.placeOrderAndWait("order-1"));

                assertThat(mailThreads.awaitFirst(Duration.ofSeconds(5))).startsWith("invoice-mail-");
                assertThat(request.isDone()).isFalse();
                mailServer.countDown();
                assertThat(request.get(5, TimeUnit.SECONDS)).isEqualTo("placed order-1");
            } finally {
                mailServer.countDown();
                Pools.shutdownAndAwait(requests);
            }
        });
    }

    @Test
    @DisplayName("Q13.25 · after: placeOrder returns while the mail is still being sent on an invoice-mail thread")
    void q13_25_callThroughAnotherBeanReturnsAtOnce() {
        ThreadLog mailThreads = new ThreadLog();
        CountDownLatch mailServer = new CountDownLatch(1);
        mailContext(mailThreads, mailServer).run(context -> {
            try {
                String placed = context.getBean(Q13_25OrderService.class).placeOrder("order-1");

                assertThat(placed).isEqualTo("placed order-1");
                assertThat(mailThreads.awaitFirst(Duration.ofSeconds(5))).startsWith("invoice-mail-");
            } finally {
                mailServer.countDown();
            }
        });
    }

    @Test
    @DisplayName("Q13.25 · after: 2 mail threads and a queue of 3 hold five invoices; the sixth order defers its"
            + " invoice instead of queueing")
    void q13_25_boundedMailExecutorDefers() {
        ThreadLog mailThreads = new ThreadLog();
        CountDownLatch mailServer = new CountDownLatch(1);
        mailContext(mailThreads, mailServer).run(context -> {
            Q13_25OrderService orders = context.getBean(Q13_25OrderService.class);
            ThreadPoolTaskExecutor executor = context.getBean(Q13_25MailConfig.EXECUTOR, ThreadPoolTaskExecutor.class);
            try {
                List<String> placed = new ArrayList<>();
                for (int i = 1; i <= 6; i++) {
                    placed.add(orders.placeOrder("order-" + i));
                }

                assertThat(placed.subList(0, 5)).allMatch(result -> !result.endsWith("deferred"));
                assertThat(placed.get(5)).isEqualTo("placed order-6, invoice deferred");
                assertThat(orders.deferredInvoices()).containsExactly("order-6");
                assertThat(executor.getPoolSize()).isEqualTo(2);
                assertThat(executor.getQueueSize()).isEqualTo(3);
            } finally {
                mailServer.countDown();
            }
        });
    }

    @Test
    @DisplayName("Q13.27 · the reviewed code: neither the @Async method nor its default-pool stage sees the request ID"
            + " or the tenant")
    void q13_27_reviewedCodeLosesTheContext() {
        FRAUD_CHECK.withBean(Q13_27FraudCheck.class).run(context -> {
            List<Seen> seen = withRequestContext(
                    () -> context.getBean(Q13_27FraudCheck.class).check("pay-1"));

            assertThat(seen.get(0).thread()).startsWith("task-");
            assertThat(seen.get(1).thread()).startsWith("ForkJoinPool.commonPool-worker-");
            assertThat(seen).allSatisfy(step -> {
                assertThat(step.requestId()).isNull();
                assertThat(step.tenant()).isNull();
            });
        });
    }

    @Test
    @DisplayName("Q13.27 · decorator beans fix the @Async method, but the stage on the default pool still sees nothing")
    void q13_27_decoratorsDoNotReachTheDefaultPool() {
        FRAUD_CHECK
                .withBean(Q13_27FraudCheck.class)
                .withBean(MdcTaskDecorator.class)
                .withBean(TenantTaskDecorator.class)
                .run(context -> {
                    List<Seen> seen = withRequestContext(
                            () -> context.getBean(Q13_27FraudCheck.class).check("pay-1"));

                    assertThat(seen.get(0))
                            .extracting(Seen::requestId, Seen::tenant)
                            .containsExactly("req-7", "acme");
                    assertThat(seen.get(1).thread()).startsWith("ForkJoinPool.commonPool-worker-");
                    assertThat(seen.get(1))
                            .extracting(Seen::requestId, Seen::tenant)
                            .containsExactly(null, null);
                });
    }

    @Test
    @DisplayName("Q13.27 · the fix: decorator beans and no hop to the default pool; both steps see the request ID and"
            + " the tenant")
    void q13_27_fixedCodeKeepsTheContext() {
        FRAUD_CHECK
                .withBean(Q13_27FraudCheckFixed.class)
                .withBean(MdcTaskDecorator.class)
                .withBean(TenantTaskDecorator.class)
                .run(context -> {
                    List<Seen> seen = withRequestContext(
                            () -> context.getBean(Q13_27FraudCheckFixed.class).check("pay-1"));

                    assertThat(seen).hasSize(2).allSatisfy(step -> {
                        assertThat(step.thread()).startsWith("task-");
                        assertThat(step.requestId()).isEqualTo("req-7");
                        assertThat(step.tenant()).isEqualTo("acme");
                    });
                });
    }

    private static final ApplicationContextRunner SPRING_ASYNC = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class));

    private static final ApplicationContextRunner FRAUD_CHECK = SPRING_ASYNC
            .withUserConfiguration(AsyncConfig.class)
            .withPropertyValues("spring.task.execution.pool.core-size=1");

    private static ApplicationContextRunner mailContext(ThreadLog mailThreads, CountDownLatch mailServer) {
        return SPRING_ASYNC
                .withUserConfiguration(Q13_25MailConfig.class)
                .withBean(Q13_25Mailer.class, () -> new Q13_25Mailer(mailThreads, mailServer))
                .withBean(Q13_25OrderService.class);
    }

    // Runs the call as a request would: request ID in the MDC, tenant in its holder, both removed afterwards.
    private static List<Seen> withRequestContext(java.util.concurrent.Callable<CompletableFuture<List<Seen>>> call)
            throws Exception {
        MDC.put("requestId", "req-7");
        RequestTenant.set("acme");
        try {
            return call.call().get(5, TimeUnit.SECONDS);
        } finally {
            MDC.clear();
            RequestTenant.clear();
        }
    }

    // Fake downstream calls for Q13.23: each records its thread and how many calls were in flight at once.
    private static final class CallTracker {

        private final AtomicInteger inFlight = new AtomicInteger();
        private final AtomicInteger maxInFlight = new AtomicInteger();
        private final AtomicInteger calls = new AtomicInteger();
        private final List<String> threads = new java.util.concurrent.CopyOnWriteArrayList<>();

        Q13_23.Call answering(String value) {
            return () -> tracked(() -> value);
        }

        Q13_23.Call failing(Exception failure) {
            return () -> tracked(() -> {
                throw failure;
            });
        }

        // Counts down and waits for the others: it returns only if all calls of the latch are in flight at once.
        Q13_23.Call meeting(CountDownLatch all, String value) {
            return () -> tracked(() -> {
                all.countDown();
                if (!all.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the calls were not in flight at the same time");
                }
                return value;
            });
        }

        Q13_23.Call blockedUntil(CountDownLatch release, String value) {
            return () -> tracked(() -> {
                release.await(10, TimeUnit.SECONDS);
                return value;
            });
        }

        private String tracked(Q13_23.Call call) throws Exception {
            calls.incrementAndGet();
            threads.add(Thread.currentThread().getName());
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                return call.fetch();
            } finally {
                inFlight.decrementAndGet();
            }
        }

        int inFlight() {
            return inFlight.get();
        }

        int maxInFlight() {
            return maxInFlight.get();
        }

        int calls() {
            return calls.get();
        }

        List<String> threads() {
            return List.copyOf(threads);
        }
    }

    // Executes `count` tasks that share one release latch, so releasing any of them releases all.
    private static List<BlockingTask> blockingTasks(ThreadPoolExecutor pool, int count) {
        CountDownLatch release = new CountDownLatch(1);
        List<BlockingTask> tasks = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            BlockingTask task = new BlockingTask(release);
            tasks.add(task);
            pool.execute(task);
        }
        return tasks;
    }
}
