package dev.interview.concurrency.m13.s10;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AsyncProxyTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    private final ApplicationContextRunner boot = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
            .withBean(ThreadLog.class)
            .withBean(AsyncReports.class)
            .withBean(SelfCallingReports.class);

    @Test
    @DisplayName("M13 §10 · without @EnableAsync an @Async method runs on the calling thread")
    void withoutEnableAsyncTheCallerRunsIt() {
        boot.run(context -> {
            AsyncReports reports = context.getBean(AsyncReports.class);

            reports.refresh("daily");

            assertThat(AopUtils.isAopProxy(reports)).isFalse();
            assertThat(context.getBean(ThreadLog.class).awaitFirst(BOUND))
                    .isEqualTo(Thread.currentThread().getName());
        });
    }

    @Test
    @DisplayName("M13 §10 · with @EnableAsync it runs on a task- thread of Boot's executor")
    void withEnableAsyncBootsExecutorRunsIt() {
        boot.withUserConfiguration(AsyncConfig.class).run(context -> {
            AsyncReports reports = context.getBean(AsyncReports.class);

            reports.refresh("daily");

            assertThat(AopUtils.isAopProxy(reports)).isTrue();
            assertThat(context.getBean(ThreadLog.class).awaitFirst(BOUND)).startsWith("task-");
        });
    }

    @Test
    @DisplayName("M13 §10 · self-invocation of an @Async method runs on the caller")
    void selfInvocationBypassesTheProxy() {
        boot.withUserConfiguration(AsyncConfig.class).run(context -> {
            SelfCallingReports reports = context.getBean(SelfCallingReports.class);

            reports.renderAll();

            assertThat(context.getBean(ThreadLog.class).awaitFirst(BOUND))
                    .isEqualTo(Thread.currentThread().getName());
        });
    }

    @Test
    @DisplayName("M13 §10 · the same method called through the proxy runs on a task- thread")
    void theSameMethodThroughTheProxyIsAsync() {
        boot.withUserConfiguration(AsyncConfig.class).run(context -> {
            context.getBean(SelfCallingReports.class).render("daily");

            assertThat(context.getBean(ThreadLog.class).awaitFirst(BOUND)).startsWith("task-");
        });
    }

    @Test
    @DisplayName("M13 §10 · a package-private @Async method called through a class-based proxy is asynchronous")
    void packagePrivateMethodThroughTheProxy() {
        boot.withUserConfiguration(AsyncConfig.class).run(context -> {
            context.getBean(SelfCallingReports.class).renderPackagePrivate("daily");

            assertThat(context.getBean(ThreadLog.class).awaitFirst(BOUND)).startsWith("task-");
        });
    }

    @Test
    @DisplayName("M13 §10 · a private @Async method runs on the caller: the proxy cannot override it")
    void privateMethodRunsOnTheCaller() {
        boot.withUserConfiguration(AsyncConfig.class).run(context -> {
            context.getBean(SelfCallingReports.class).renderPrivateFromInside("daily");

            assertThat(context.getBean(ThreadLog.class).awaitFirst(BOUND))
                    .isEqualTo(Thread.currentThread().getName());
        });
    }
}
