package dev.interview.concurrency.m13.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTask;

class BootSchedulerTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    private final ApplicationContextRunner boot = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withUserConfiguration(SchedulingConfig.class)
            .withBean(JobGate.class);

    @Test
    @DisplayName("M13 §10 · Boot's scheduler is a ThreadPoolTaskScheduler with one scheduling- thread")
    void oneSchedulingThread() {
        boot.run(context -> {
            ThreadPoolTaskScheduler scheduler = context.getBean("taskScheduler", ThreadPoolTaskScheduler.class);

            assertThat(scheduler.getScheduledThreadPoolExecutor().getCorePoolSize())
                    .isEqualTo(1);
            assertThat(scheduler.getThreadNamePrefix()).isEqualTo("scheduling-");
        });
    }

    @RepeatedTest(3)
    @DisplayName("M13 §10 · Boot's scheduler has one scheduling- thread, so a blocked @Scheduled job delays another")
    void blockedJobDelaysTheOther() {
        boot.withBean(ThreadLog.class).withBean(NightlyJobs.class).run(context -> {
            JobGate gate = context.getBean(JobGate.class);
            NightlyJobs jobs = context.getBean(NightlyJobs.class);
            try {
                assertThat(gate.awaitStarted(BOUND)).isTrue();
                ScheduledTask refresh =
                        taskNamed(context.getBean(ScheduledAnnotationBeanPostProcessor.class), "refreshCache");

                await().atMost(BOUND).until(() -> refresh.nextExecution() == null);

                assertThat(context.getBean(ThreadLog.class).threads()).containsExactly("scheduling-1");
                assertThat(jobs.refreshes()).isZero();
            } finally {
                gate.open();
            }
            await().atMost(BOUND).until(() -> jobs.refreshes() > 0);
        });
    }

    @RepeatedTest(3)
    @DisplayName("M13 §10 · with spring.task.scheduling.pool.size=2 the other job runs while one is blocked")
    void secondThreadLetsTheOtherJobRun() {
        boot.withPropertyValues("spring.task.scheduling.pool.size=2")
                .withBean(ThreadLog.class)
                .withBean(NightlyJobs.class)
                .run(context -> {
                    JobGate gate = context.getBean(JobGate.class);
                    NightlyJobs jobs = context.getBean(NightlyJobs.class);
                    try {
                        assertThat(gate.awaitStarted(BOUND)).isTrue();

                        await().atMost(BOUND).until(() -> jobs.refreshes() >= 3);
                    } finally {
                        gate.open();
                    }
                });
    }

    @RepeatedTest(3)
    @DisplayName("M13 §10 · a fixedRate job that overruns its period never runs twice at once, even with two threads")
    void fixedRateNeverOverlaps() {
        boot.withPropertyValues("spring.task.scheduling.pool.size=2")
                .withBean(OverrunningJob.class)
                .run(context -> {
                    JobGate gate = context.getBean(JobGate.class);
                    OverrunningJob job = context.getBean(OverrunningJob.class);

                    assertThat(gate.awaitStarted(BOUND)).isTrue();
                    gate.open();
                    await().atMost(BOUND).until(() -> job.runs() >= 5);

                    assertThat(job.maxInFlight()).isEqualTo(1);
                });
    }

    @RepeatedTest(3)
    @DisplayName("M13 §10 · an exception in a @Scheduled method is logged and the schedule keeps running")
    void exceptionDoesNotCancelTheSchedule() {
        boot.withBean(FailingJob.class).run(context -> {
            FailingJob job = context.getBean(FailingJob.class);

            await().atMost(BOUND).until(() -> job.runs() >= 3);
        });
    }

    private static ScheduledTask taskNamed(ScheduledAnnotationBeanPostProcessor processor, String method) {
        return processor.getScheduledTasks().stream()
                .filter(task -> task.toString().endsWith("." + method))
                .findFirst()
                .orElseThrow();
    }
}
