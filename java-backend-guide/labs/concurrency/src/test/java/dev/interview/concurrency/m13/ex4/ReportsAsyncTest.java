package dev.interview.concurrency.m13.ex4;

import static dev.interview.concurrency.m13.ex4.ReportsAsyncConfiguration.REPORTS_EXECUTOR;
import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeoutException;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.AbstractApplicationContext;
import org.springframework.context.support.DefaultLifecycleProcessor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class ReportsAsyncTest {

    private static final Duration BOUND = Duration.ofSeconds(5);
    private static final Duration PERIOD = Duration.ofMillis(200);
    private static final String CORE_1 = "reports.executor.core-size=1";
    private static final String MAX_1 = "reports.executor.max-size=1";
    private static final RequestContext ALICE = new RequestContext("req-1", "alice");
    private static final RequestContext BOB = new RequestContext("req-7", "bob");

    // A Boot application: the task-execution auto-configuration is present, and backs off for our executor.
    private final ApplicationContextRunner reports = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
            .withUserConfiguration(ReportsAsyncConfiguration.class);

    @Test
    @DisplayName("Ex13.4 · (1) the @Async method runs on a reports- thread and the caller gets its CompletableFuture"
            + " while the work is still running")
    void runsOnTheReportsPool() {
        GatedSource source = GatedSource.held();
        reports.withBean(ReportSource.class, () -> source).run(context -> {
            CompletableFuture<Report> report =
                    context.getBean(ReportService.class).render("sales");
            try {
                assertThat(source.awaitStarted(1, BOUND)).isTrue();
                assertThat(report).isNotDone();
            } finally {
                source.release();
            }

            assertThat(get(report).renderedOn()).startsWith("reports-");
            assertThat(get(report).body()).isEqualTo("body of sales");
        });
    }

    @Test
    @DisplayName("Ex13.4 · (1) the reports executor takes its bounds from reports.executor.*, and Boot defines no"
            + " applicationTaskExecutor next to it")
    void executorIsBoundedAndNamed() {
        reports.withBean(ReportSource.class, GatedSource::open)
                .withPropertyValues(
                        "reports.executor.core-size=2",
                        "reports.executor.max-size=3",
                        "reports.executor.queue-capacity=5")
                .run(context -> {
                    ThreadPoolTaskExecutor executor = context.getBean(REPORTS_EXECUTOR, ThreadPoolTaskExecutor.class);

                    assertThat(executor.getCorePoolSize()).isEqualTo(2);
                    assertThat(executor.getMaxPoolSize()).isEqualTo(3);
                    assertThat(executor.getThreadPoolExecutor().getQueue().remainingCapacity())
                            .isEqualTo(5);
                    assertThat(executor.getThreadNamePrefix()).isEqualTo("reports-");
                    assertThat(context).doesNotHaveBean("applicationTaskExecutor");
                });
    }

    @Test
    @DisplayName("Ex13.4 · (1) an unbounded reports queue is refused: queue-capacity=0 fails the context at startup")
    void unboundedQueueIsRefused() {
        reports.withBean(ReportSource.class, GatedSource::open)
                .withPropertyValues("reports.executor.queue-capacity=0")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("queue-capacity must be bounded and positive"));
    }

    @Test
    @DisplayName("Ex13.4 · (2) the decorator copies the MDC request ID and the RequestContext into the task, then"
            + " clears both: the next task on the same thread sees neither")
    void contextIsCopiedThenCleared() {
        reports.withBean(ReportSource.class, GatedSource::open)
                .withPropertyValues(CORE_1, MAX_1)
                .run(context -> {
                    ReportService service = context.getBean(ReportService.class);

                    Report during = get(Requests.as(ALICE, () -> service.render("a")));
                    Report next = get(service.render("b"));

                    assertThat(during.renderedOn()).isEqualTo("reports-1");
                    assertThat(during.requestId()).isEqualTo("req-1");
                    assertThat(during.userId()).isEqualTo("alice");
                    assertThat(next.renderedOn()).isEqualTo("reports-1");
                    assertThat(next.requestId()).isNull();
                    assertThat(next.userId()).isNull();
                });
    }

    @RepeatedTest(20)
    @DisplayName("Ex13.4 · (2) four requests submitting at the same time onto two reports threads: every report"
            + " carries its own request's ID and user, never another request's")
    void concurrentRequestsSeeOnlyTheirOwnContext() {
        reports.withBean(ReportSource.class, GatedSource::open)
                .withPropertyValues("reports.executor.core-size=2", "reports.executor.max-size=2")
                .run(context -> {
                    ReportService service = context.getBean(ReportService.class);
                    ExecutorService requestThreads = Executors.newFixedThreadPool(4);
                    try {
                        List<Future<List<Report>>> perRequest = IntStream.range(0, 4)
                                .mapToObj(i -> requestThreads.submit(() -> Requests.as(
                                        new RequestContext("req-" + i, "user-" + i), () -> renderTen(service, i))))
                                .toList();

                        for (int i = 0; i < 4; i++) {
                            List<Report> seen = perRequest.get(i).get(BOUND.toNanos(), NANOSECONDS);
                            assertThat(seen).hasSize(10);
                            assertThat(seen).extracting(Report::requestId).containsOnly("req-" + i);
                            assertThat(seen).extracting(Report::userId).containsOnly("user-" + i);
                            assertThat(seen).extracting(Report::renderedOn).allMatch(t -> t.startsWith("reports-"));
                        }
                    } finally {
                        Pools.shutdownAndAwait(requestThreads, BOUND);
                    }
                });
    }

    @Test
    @DisplayName("Ex13.4 · (3) a void @Async method that throws reaches the custom AsyncUncaughtExceptionHandler"
            + " with the method name and the request ID, on the reports thread")
    void voidFailureReachesTheHandler() {
        reports.withBean(ReportSource.class, GatedSource::open).run(context -> {
            ReportService service = context.getBean(ReportService.class);

            Requests.as(BOB, () -> {
                service.refresh("inventory"); // returns normally: the caller has nothing to receive a failure
                return null;
            });
            ReportFailure failure = context.getBean(ReportFailures.class).next(BOUND);

            assertThat(failure).isNotNull();
            assertThat(failure.method()).isEqualTo("refresh");
            assertThat(failure.requestId()).isEqualTo("req-7");
            assertThat(failure.thread()).startsWith("reports-");
            assertThat(failure.failure())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("source down while refreshing inventory");
            assertThat(context.getBean(ReportFailures.class).all()).hasSize(1);
        });
    }

    @Test
    @DisplayName("Ex13.4 · (4) with its one thread busy and its queue full, the executor refuses the call at once"
            + " with TaskRejectedException, counts it, and never runs it")
    void fullExecutorRejectsAtTheCall() {
        GatedSource source = GatedSource.held();
        reports.withBean(ReportSource.class, () -> source)
                .withPropertyValues(CORE_1, MAX_1, "reports.executor.queue-capacity=1")
                .run(context -> {
                    ReportService service = context.getBean(ReportService.class);
                    CountingRejectionHandler rejections = context.getBean(CountingRejectionHandler.class);
                    try {
                        CompletableFuture<Report> running = service.render("a");
                        assertThat(source.awaitStarted(1, BOUND)).isTrue();
                        CompletableFuture<Report> queued = service.render("b");

                        assertThatThrownBy(() -> service.render("c")).isInstanceOf(TaskRejectedException.class);
                        assertThat(rejections.rejected()).isEqualTo(1);

                        source.release();
                        assertThat(List.of(get(running), get(queued)))
                                .extracting(Report::reportId)
                                .containsExactly("a", "b");
                        assertThat(source.loaded()).containsExactly("a", "b");
                    } finally {
                        source.release();
                    }
                });
    }

    @Test
    @DisplayName("Ex13.4 · (4) the desk turns the rejection into TryLater with the configured Retry-After, and"
            + " accepts again once the executor has room")
    void deskMapsRejectionToTryLater() {
        GatedSource source = GatedSource.held();
        reports.withBean(ReportSource.class, () -> source)
                .withPropertyValues(
                        CORE_1, MAX_1, "reports.executor.queue-capacity=1", "reports.executor.retry-after=15s")
                .run(context -> {
                    ReportDesk desk = context.getBean(ReportDesk.class);
                    try {
                        ReportOutcome running = desk.request("a");
                        assertThat(source.awaitStarted(1, BOUND)).isTrue();
                        ReportOutcome queued = desk.request("b");

                        assertThat(desk.request("c"))
                                .isEqualTo(new ReportOutcome.TryLater("c", Duration.ofSeconds(15)));
                        assertThat(context.getBean(CountingRejectionHandler.class)
                                        .rejected())
                                .isEqualTo(1);

                        source.release();
                        assertThat(List.of(reportOf(running), reportOf(queued)))
                                .extracting(Report::reportId)
                                .containsExactly("a", "b");
                        assertThat(reportOf(desk.request("d")).reportId()).isEqualTo("d");
                    } finally {
                        source.release();
                    }
                });
    }

    @Test
    @DisplayName("Ex13.4 · (5) contrast: called from inside the bean, the same @Async method runs on the caller's"
            + " thread and returns an already completed future")
    void selfInvocationBypassesTheProxy() {
        reports.withBean(ReportSource.class, GatedSource::open).run(context -> {
            ReportService service = context.getBean(ReportService.class);

            CompletableFuture<Report> fromInside = service.renderDaily();
            CompletableFuture<Report> throughProxy = service.render("daily");

            assertThat(AopUtils.isAopProxy(service)).isTrue();
            assertThat(fromInside).isDone();
            assertThat(fromInside.resultNow().renderedOn())
                    .isEqualTo(Thread.currentThread().getName());
            assertThat(get(throughProxy).renderedOn()).startsWith("reports-");
        });
    }

    @Test
    @DisplayName("Ex13.4 · (6) context close waits for the running and the queued call, which then finish"
            + " uninterrupted")
    void closeWaitsForTheWork() {
        GatedSource source = GatedSource.held();
        reports.withBean(ReportSource.class, () -> source)
                .withPropertyValues(CORE_1, MAX_1)
                .run(context -> {
                    ReportService service = context.getBean(ReportService.class);
                    CompletableFuture<Report> running = service.render("a");
                    CompletableFuture<Report> queued = service.render("b");
                    assertThat(source.awaitStarted(1, BOUND)).isTrue();

                    Thread closer = Thread.ofPlatform().name("closer").start(context::close);
                    try {
                        await().atMost(BOUND).until(() -> inAwaitTermination(closer));
                        assertThat(running).isNotDone();
                        assertThat(queued).isNotDone();
                    } finally {
                        source.release();
                    }
                    closer.join(BOUND);

                    assertThat(closer.isAlive()).isFalse();
                    assertThat(List.of(get(running), get(queued)))
                            .extracting(Report::reportId)
                            .containsExactly("a", "b");
                    assertThat(source.interrupted()).isEmpty();
                });
    }

    @Test
    @DisplayName("Ex13.4 · (6) work that outlives reports.executor.await-termination is interrupted when the period"
            + " ends, and the call still queued fails with a CancellationException instead of hanging")
    void closeStopsWorkPastThePeriod() {
        GatedSource source = GatedSource.held(); // never released: the work outlives the period
        reports.withBean(ReportSource.class, () -> source)
                .withPropertyValues(CORE_1, MAX_1, "reports.executor.await-termination=" + PERIOD.toMillis() + "ms")
                .run(context -> {
                    ReportService service = context.getBean(ReportService.class);
                    GracefulTaskExecutor executor = context.getBean(GracefulTaskExecutor.class);
                    CompletableFuture<Report> running = service.render("a");
                    CompletableFuture<Report> queued = service.render("b");
                    assertThat(source.awaitStarted(1, BOUND)).isTrue();

                    Duration took = timed(context::close);

                    assertThat(took).isGreaterThanOrEqualTo(PERIOD).isLessThan(BOUND);
                    assertThat(executor.getThreadPoolExecutor().awaitTermination(BOUND.toNanos(), NANOSECONDS))
                            .isTrue();
                    assertThat(source.interrupted()).containsExactly("a");
                    assertThatThrownBy(() -> running.get(BOUND.toNanos(), NANOSECONDS))
                            .isInstanceOf(ExecutionException.class)
                            .cause()
                            .hasMessage("interrupted while loading a");
                    assertThat(queued).isCancelled();
                    assertThat(source.loaded()).isEmpty();
                });
    }

    @Test
    @DisplayName("Ex13.4 · (6) contrast: a plain ThreadPoolTaskExecutor with the same two settings returns from"
            + " shutdown after the period and leaves the work running, uninterrupted")
    void plainExecutorLeavesWorkRunningPastThePeriod() throws Exception {
        ThreadPoolTaskExecutor plain = new ThreadPoolTaskExecutor();
        plain.setCorePoolSize(1);
        plain.setMaxPoolSize(1);
        plain.setThreadNamePrefix("plain-");
        plain.setWaitForTasksToCompleteOnShutdown(true);
        plain.setAwaitTerminationMillis(PERIOD.toMillis());
        plain.initialize();
        GatedSource source = GatedSource.held();
        try {
            CompletableFuture<String> work = plain.submitCompletable(() -> source.load("a"));
            assertThat(source.awaitStarted(1, BOUND)).isTrue();

            Duration took = timed(plain::destroy); // what context close calls on the bean

            assertThat(took).isGreaterThanOrEqualTo(PERIOD).isLessThan(BOUND);
            assertThat(work).isNotDone();
            assertThat(plain.getThreadPoolExecutor().isTerminated()).isFalse();
            source.release();
            assertThat(work.get(BOUND.toNanos(), NANOSECONDS)).isEqualTo("body of a");
            assertThat(source.interrupted()).isEmpty();
        } finally {
            source.release();
            Pools.shutdownAndAwait(plain.getThreadPoolExecutor(), BOUND);
        }
    }

    @Test
    @DisplayName("Ex13.4 · (6) contrast: with Spring's default shutdown, close waits for the running call only up"
            + " to the lifecycle phase timeout, then interrupts it, and the queued call's future never completes")
    void springDefaultsStrandTheQueuedCall() {
        GatedSource source = GatedSource.held();
        new ApplicationContextRunner()
                .withUserConfiguration(DefaultShutdownConfiguration.class)
                .withBean(ReportSource.class, () -> source)
                .withBean(
                        AbstractApplicationContext.LIFECYCLE_PROCESSOR_BEAN_NAME,
                        DefaultLifecycleProcessor.class,
                        ReportsAsyncTest::quickLifecycle)
                .run(context -> {
                    ReportService service = context.getBean(ReportService.class);
                    ThreadPoolTaskExecutor executor = context.getBean(REPORTS_EXECUTOR, ThreadPoolTaskExecutor.class);
                    CompletableFuture<Report> running = service.render("a");
                    CompletableFuture<Report> queued = service.render("b");
                    assertThat(source.awaitStarted(1, BOUND)).isTrue();

                    Duration took = timed(context::close);

                    assertThat(took).isGreaterThanOrEqualTo(PERIOD).isLessThan(BOUND);
                    assertThat(executor.getThreadPoolExecutor().awaitTermination(BOUND.toNanos(), NANOSECONDS))
                            .isTrue(); // the default shutdown does not wait for the interrupted task to end
                    assertThat(source.interrupted()).containsExactly("a");
                    assertThat(running).isCompletedExceptionally();
                    assertThat(queued).isNotDone(); // the pool has terminated: no thread is left to complete it
                });
    }

    // The same service on a ThreadPoolTaskExecutor left at Spring's shutdown defaults.
    @Configuration(proxyBeanMethods = false)
    @EnableAsync
    static class DefaultShutdownConfiguration {

        @Bean(REPORTS_EXECUTOR)
        ThreadPoolTaskExecutor reportsExecutor() {
            ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(1);
            executor.setMaxPoolSize(1);
            executor.setQueueCapacity(5);
            executor.setThreadNamePrefix("reports-");
            return executor;
        }

        @Bean
        ReportService reportService(ReportSource source) {
            return new ReportService(source);
        }
    }

    private static Report reportOf(ReportOutcome outcome) {
        assertThat(outcome).isInstanceOf(ReportOutcome.Accepted.class);
        return get(((ReportOutcome.Accepted) outcome).report());
    }

    private static DefaultLifecycleProcessor quickLifecycle() {
        DefaultLifecycleProcessor processor = new DefaultLifecycleProcessor();
        processor.setTimeoutPerShutdownPhase(PERIOD.toMillis()); // plain Spring's default is 10 s, Boot's 30 s
        return processor;
    }

    private static List<Report> renderTen(ReportService service, int request) {
        List<CompletableFuture<Report>> futures = IntStream.range(0, 10)
                .mapToObj(k -> service.render("r-" + request + "-" + k))
                .toList();
        return futures.stream().map(CompletableFuture::join).toList();
    }

    private static boolean inAwaitTermination(Thread closer) {
        return Arrays.stream(closer.getStackTrace())
                .anyMatch(frame -> frame.getClassName().equals(ThreadPoolExecutor.class.getName())
                        && frame.getMethodName().equals("awaitTermination"));
    }

    private static Duration timed(Runnable action) {
        long start = System.nanoTime();
        action.run();
        return Duration.ofNanos(System.nanoTime() - start);
    }

    private static <T> T get(CompletableFuture<T> future) {
        try {
            return future.get(BOUND.toNanos(), NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted while waiting", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new AssertionError("no result within " + BOUND, e);
        }
    }
}
