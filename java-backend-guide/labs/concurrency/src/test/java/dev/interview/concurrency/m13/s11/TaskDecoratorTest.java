package dev.interview.concurrency.m13.s11;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.s10.AsyncConfig;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.util.ClassUtils;

class TaskDecoratorTest {

    private static final long BOUND_SECONDS = 5;

    private final ApplicationContextRunner boot = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
            .withUserConfiguration(AsyncConfig.class)
            .withBean(ContextReader.class)
            .withPropertyValues("spring.task.execution.pool.core-size=1");

    @AfterEach
    void clearCaller() {
        MDC.clear();
        RequestTenant.clear();
    }

    @Test
    @DisplayName("M13 §11 · without a decorator the MDC set on the caller is empty in an @Async method")
    void noDecoratorNoMdc() {
        boot.run(context -> {
            MDC.put("requestId", "req-1");

            Seen seen = context.getBean(ContextReader.class).read().get(BOUND_SECONDS, TimeUnit.SECONDS);

            assertThat(seen.thread()).startsWith("task-");
            assertThat(seen.requestId()).isNull();
        });
    }

    @Test
    @DisplayName("M13 §11 · a TaskDecorator bean copies the MDC into an @Async method and clears it after")
    void decoratorCopiesThenClears() {
        boot.withBean(MdcTaskDecorator.class).run(context -> {
            ContextReader reader = context.getBean(ContextReader.class);
            MDC.put("requestId", "req-1");

            Seen during = reader.read().get(BOUND_SECONDS, TimeUnit.SECONDS);
            MDC.clear();
            Seen next = reader.read().get(BOUND_SECONDS, TimeUnit.SECONDS);

            assertThat(during.requestId()).isEqualTo("req-1");
            assertThat(next.thread()).isEqualTo(during.thread());
            assertThat(next.requestId()).isNull();
        });
    }

    @Test
    @DisplayName("M13 §11 · two TaskDecorator beans: Boot composes them and both apply to the @Async thread")
    void bootComposesSeveralDecorators() {
        boot.withBean(MdcTaskDecorator.class)
                .withBean(TenantTaskDecorator.class)
                .run(context -> {
                    MDC.put("requestId", "req-2");
                    RequestTenant.set("acme");

                    Seen seen = context.getBean(ContextReader.class).read().get(BOUND_SECONDS, TimeUnit.SECONDS);

                    assertThat(seen.requestId()).isEqualTo("req-2");
                    assertThat(seen.tenant()).isEqualTo("acme");
                });
    }

    @Test
    @DisplayName("M13 §11 · spring.task.execution.propagate-context=true registers no decorator when Micrometer's"
            + " context-propagation library is absent")
    void propagateContextNeedsTheLibrary() {
        boot.withPropertyValues("spring.task.execution.propagate-context=true").run(context -> {
            MDC.put("requestId", "req-3");

            Seen seen = context.getBean(ContextReader.class).read().get(BOUND_SECONDS, TimeUnit.SECONDS);

            assertThat(ClassUtils.isPresent("io.micrometer.context.ContextSnapshot", null))
                    .isFalse();
            assertThat(context).doesNotHaveBean(ContextPropagatingTaskDecorator.class);
            assertThat(seen.requestId()).isNull();
        });
    }
}
