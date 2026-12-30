package dev.interview.concurrency.m13.s10;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.AsyncConfigurer;

class AsyncExceptionsTest {

    private final ApplicationContextRunner boot = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
            .withUserConfiguration(AsyncConfig.class)
            .withBean(ThreadLog.class)
            .withBean(AsyncReports.class)
            .withBean(CapturedFailures.class)
            .withBean(CapturingAsyncHandler.class);

    @Test
    @DisplayName("M13 §10 · a void @Async method's exception reaches the AsyncUncaughtExceptionHandler, not the caller")
    void voidMethodFailureGoesToTheHandler() {
        boot.run(context -> {
            context.getBean(AsyncReports.class).purge("daily");

            String captured = context.getBean(CapturedFailures.class).first().get(5, TimeUnit.SECONDS);

            assertThat(captured).matches("purge on task-\\d+: purge failed for daily");
        });
    }

    @Test
    @DisplayName(
            "M13 §10 · Boot wraps an AsyncConfigurer bean: no executor of its own means Boot's executor runs @Async")
    void bootWrapsTheAsyncConfigurer() {
        boot.run(context -> {
            assertThat(context.getBean(AsyncConfigurer.class)).isNotInstanceOf(CapturingAsyncHandler.class);
            assertThat(context.getBean(AsyncConfigurer.class).getAsyncUncaughtExceptionHandler())
                    .isInstanceOf(CapturingAsyncHandler.class);
            assertThat(context.getBean(AsyncConfigurer.class).getAsyncExecutor())
                    .isSameAs(context.getBean("applicationTaskExecutor"));
        });
    }
}
