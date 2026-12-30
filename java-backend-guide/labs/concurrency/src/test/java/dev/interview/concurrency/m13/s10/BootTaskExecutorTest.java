package dev.interview.concurrency.m13.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class BootTaskExecutorTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    private final ApplicationContextRunner boot = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
            .withUserConfiguration(AsyncConfig.class);

    @Test
    @DisplayName("M13 §10 · Boot's executor defaults: core 8, max and queue Integer.MAX_VALUE, core timeout on, 60 s")
    void bootDefaults() {
        boot.run(context -> {
            ThreadPoolTaskExecutor executor = context.getBean("applicationTaskExecutor", ThreadPoolTaskExecutor.class);

            assertThat(executor.getCorePoolSize()).isEqualTo(8);
            assertThat(executor.getMaxPoolSize()).isEqualTo(Integer.MAX_VALUE);
            assertThat(executor.getQueueCapacity()).isEqualTo(Integer.MAX_VALUE);
            assertThat(executor.getKeepAliveSeconds()).isEqualTo(60);
            assertThat(executor.getThreadPoolExecutor().allowsCoreThreadTimeOut())
                    .isTrue();
            assertThat(executor.getThreadNamePrefix()).isEqualTo("task-");
        });
    }

    @Test
    @DisplayName("M13 §10 · Boot's executor stays at 8 threads while its queue grows")
    void neverGrowsPastTheCore() {
        boot.withBean(BlockingReports.class).run(context -> {
            BlockingReports reports = context.getBean(BlockingReports.class);
            ThreadPoolTaskExecutor executor = context.getBean("applicationTaskExecutor", ThreadPoolTaskExecutor.class);
            CountDownLatch gate = new CountDownLatch(1);
            try {
                for (int i = 0; i < 50; i++) {
                    reports.export(gate);
                }

                assertThat(executor.getPoolSize()).isEqualTo(8);
                assertThat(executor.getQueueSize()).isEqualTo(42);
            } finally {
                gate.countDown();
            }
        });
    }

    @Test
    @DisplayName("M13 §10 · spring.task.execution.pool.queue-capacity bounds the queue and a full pool rejects with"
            + " TaskRejectedException")
    void boundedQueueThenMaxThenRejection() {
        boot.withBean(BlockingReports.class)
                .withPropertyValues(
                        "spring.task.execution.pool.core-size=2",
                        "spring.task.execution.pool.max-size=3",
                        "spring.task.execution.pool.queue-capacity=2")
                .run(context -> {
                    BlockingReports reports = context.getBean(BlockingReports.class);
                    ThreadPoolTaskExecutor executor =
                            context.getBean("applicationTaskExecutor", ThreadPoolTaskExecutor.class);
                    CountDownLatch gate = new CountDownLatch(1);
                    try {
                        for (int i = 0; i < 5; i++) {
                            reports.export(gate);
                        }

                        assertThat(executor.getPoolSize()).isEqualTo(3);
                        assertThat(executor.getQueueSize()).isEqualTo(2);
                        assertThatThrownBy(() -> reports.export(gate))
                                .isInstanceOf(TaskRejectedException.class)
                                .isInstanceOf(RejectedExecutionException.class);
                    } finally {
                        gate.countDown();
                    }
                });
    }

    @Test
    @DisplayName("M13 §10 · @Async(\"name\") selects the named executor")
    void qualifierSelectsTheExecutor() {
        boot.withUserConfiguration(TwoExecutors.class)
                .withBean(ThreadLog.class)
                .withBean(Mailer.class)
                .run(context -> {
                    context.getBean(Mailer.class).send("ops@example.com");

                    assertThat(context.getBean(ThreadLog.class).awaitFirst(BOUND))
                            .startsWith("mail-");
                });
    }

    @Test
    @DisplayName("M13 §10 · an Executor bean of your own makes Boot back off: no applicationTaskExecutor")
    void bootBacksOffForAUserExecutor() {
        boot.withUserConfiguration(TwoExecutors.class)
                .run(context -> assertThat(context)
                        .doesNotHaveBean("applicationTaskExecutor")
                        .hasBean("reportExecutor")
                        .hasBean("mailExecutor"));
    }

    @Test
    @DisplayName("M13 §10 · two TaskExecutors and none named taskExecutor: a plain @Async gets a new"
            + " SimpleAsyncTaskExecutor thread")
    void ambiguousDefaultFallsBackToAThreadPerCall() {
        boot.withUserConfiguration(TwoExecutors.class)
                .withBean(ThreadLog.class)
                .withBean(Mailer.class)
                .run(context -> {
                    context.getBean(Mailer.class).sendWithDefault("ops@example.com");

                    assertThat(context.getBean(ThreadLog.class).awaitFirst(BOUND))
                            .startsWith("SimpleAsyncTaskExecutor-");
                });
    }

    @Test
    @DisplayName("M13 §10 · spring.task.execution.mode=force keeps Boot's executor for @Async next to your own")
    void forceModeKeepsBootsExecutor() {
        boot.withUserConfiguration(TwoExecutors.class)
                .withPropertyValues("spring.task.execution.mode=force")
                .withBean(ThreadLog.class)
                .withBean(Mailer.class)
                .run(context -> {
                    context.getBean(Mailer.class).sendWithDefault("ops@example.com");

                    assertThat(context).hasBean("applicationTaskExecutor");
                    assertThat(context.getBean(ThreadLog.class).awaitFirst(BOUND))
                            .startsWith("task-");
                });
    }

    @Test
    @DisplayName("M13 §10 · with spring.threads.virtual.enabled=true Boot's executor is a SimpleAsyncTaskExecutor on"
            + " virtual threads")
    void virtualThreadsExecutor() {
        boot.withPropertyValues("spring.threads.virtual.enabled=true")
                .withBean(VirtualProbe.class)
                .run(context -> {
                    assertThat(context.getBean("applicationTaskExecutor")).isInstanceOf(SimpleAsyncTaskExecutor.class);

                    String thread =
                            context.getBean(VirtualProbe.class).describe().get(5, TimeUnit.SECONDS);

                    assertThat(thread).startsWith("virtual task-");
                });
    }

    static class VirtualProbe {

        @Async
        public CompletableFuture<String> describe() {
            Thread current = Thread.currentThread();
            return CompletableFuture.completedFuture(
                    (current.isVirtual() ? "virtual " : "platform ") + current.getName());
        }
    }
}
